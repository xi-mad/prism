package com.ximad.prism.service;

import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IRerankStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;


@Service
@RequiredArgsConstructor
public class RerankService {
    private final PluginRegistry registry;

    public void applyStrategy(RecContext ctx, PipelineNode node) {
        var items = ctx.getCandidates();
        if (items == null || items.isEmpty()) return;
        for (var step : node.steps()) {
            var strategy = registry.get(PipelineStage.RERANK, step.name(), IRerankStrategy.class);
            var next = PluginContext.execute(ctx, PipelineStage.RERANK, step.name(),
                    () -> strategy.process(ctx, ctx.getCandidates(), step));
            ctx.setCandidates(next);
        }
    }
}
