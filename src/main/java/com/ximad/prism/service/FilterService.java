package com.ximad.prism.service;

import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IFilterStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;

@Service
@RequiredArgsConstructor
public class FilterService {
    private final PluginRegistry registry;

    public void applyFilters(RecContext ctx, PipelineNode node) {
        var items = ctx.getCandidates();
        if (items == null || items.isEmpty()) return;
        for (var step : node.steps()) {
            var strategy = registry.get(PipelineStage.FILTER, step.name(), IFilterStrategy.class);
            var input = items;
            items = PluginContext.execute(ctx, PipelineStage.FILTER, step.name(), () -> {
                var kept = new ArrayList<RecommendItem>();
                for (var item : input) {
                    var decision = strategy.filter(ctx, item, step);
                    if (decision.passed()) kept.add(item);
                    else if (ctx.getRequest().debugMode()) {
                        ctx.getTrace().decision(node.id(), item, "FILTERED", 0, step.name() + ": " + decision.reason());
                    }
                }
                return kept;
            });
            if (items.isEmpty()) break;
        }
        ctx.setCandidates(items);
    }
}
