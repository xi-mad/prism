package com.ximad.prism.plugin;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;

@FunctionalInterface
public interface IExperimentStrategy {
    void shunt(RecContext ctx, StepConfig config);
}
