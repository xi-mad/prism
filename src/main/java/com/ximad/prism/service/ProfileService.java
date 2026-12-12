package com.ximad.prism.service;

import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IProfileStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;


@Service
@RequiredArgsConstructor
public class ProfileService {
    private final PluginRegistry registry;

    public void loadProfile(RecContext ctx, PipelineNode node) {
        for (var step : node.steps()) {
            var strategy = registry.get(PipelineStage.PROFILE, step.name(), IProfileStrategy.class);
            PluginContext.run(ctx, PipelineStage.PROFILE, step.name(), () -> strategy.load(ctx, step));
        }
    }
}
