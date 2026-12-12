package com.ximad.prism.service;

import com.ximad.prism.config.model.StepConfig;
import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IRecallStrategy;
import com.ximad.prism.plugin.IFusionStrategy.Hit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.StructuredTaskScope;

@Service
@Slf4j
@RequiredArgsConstructor
public class RecallService {

    private final PluginRegistry registry;

    public void parallelRecall(RecContext ctx, PipelineNode node) {
        var steps = node.steps();
        if (steps.isEmpty()) return;

        // Keep the channel name with its task and merge in configuration order.
        record Channel(StepConfig step, StructuredTaskScope.Subtask<List<RecommendItem>> task) {}
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.awaitAll())) {
            var channels = new ArrayList<Channel>();
            for (var step : steps) {
                channels.add(new Channel(step, scope.fork(() -> recall(ctx, step))));
            }
            scope.join();

            ctx.getHits().clear();
            var collected = new ArrayList<RecommendItem>();
            int failed = 0;
            for (var channel : channels) {
                var task = channel.task();
                if (task.state() == StructuredTaskScope.Subtask.State.SUCCESS) {
                    int position = 0;
                    for (var item : task.get()) {
                        var hit = new Hit(channel.step().name(),
                                ++position, channel.step().weight(), item);
                        ctx.getHits().put(item, hit);
                        collected.add(item);
                    }
                } else {
                    failed++;
                    log.warn("Recall channel {} failed", channel.step().name(), task.exception());
                }
            }
            if (failed == channels.size()) throw new IllegalStateException("All recall channels failed");
            if (failed > 0) {
                var metrics = ctx.getTrace().current(PipelineStage.RECALL);
                if (metrics != null) metrics.setStatus(ExecutionStatus.PARTIAL);
            }
            ctx.setCandidates(collected);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Recall interrupted", e);
        }
    }

    private List<RecommendItem> recall(RecContext ctx, StepConfig step) {
        return PluginContext.execute(ctx, PipelineStage.RECALL, step.name(),
                () -> List.copyOf(registry.get(PipelineStage.RECALL, step.name(), IRecallStrategy.class).recall(ctx, step)));
    }
}
