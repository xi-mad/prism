package com.ximad.prism.plugin;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;

@FunctionalInterface
public interface IFilterStrategy {
    FilterResult filter(RecContext ctx, RecommendItem item, StepConfig config);
}
