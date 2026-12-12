package com.ximad.prism.service;

import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IExperimentStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;


@Service
@RequiredArgsConstructor
public class ExperimentService {
    private final PluginRegistry registry;

    public void shunt(RecContext ctx, PipelineNode node) {
        for (var step : node.steps()) {
            var strategy = registry.get(PipelineStage.EXPERIMENT, step.name(), IExperimentStrategy.class);
            PluginContext.run(ctx, PipelineStage.EXPERIMENT, step.name(), () -> strategy.shunt(ctx, step));
        }
    }
}
