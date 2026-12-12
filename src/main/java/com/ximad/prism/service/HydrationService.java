package com.ximad.prism.service;

import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IHydrationStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class HydrationService {
    private final PluginRegistry registry;

    public List<RecommendItem> fillAndRecord(RecContext ctx, PipelineNode node) {
        var items = ctx.getCandidates();
        if (items == null || items.isEmpty()) return List.of();
        for (var step : node.steps()) {
            var strategy = registry.get(PipelineStage.HYDRATION, step.name(), IHydrationStrategy.class);
            var next = PluginContext.execute(ctx, PipelineStage.HYDRATION, step.name(),
                    () -> strategy.hydrate(ctx, ctx.getCandidates(), step));
            ctx.setCandidates(next);
        }
        return ctx.getCandidates();
    }
}
