package com.ximad.prism.plugin;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import java.util.List;

@FunctionalInterface
public interface IRerankStrategy {
    List<RecommendItem> process(RecContext ctx, List<RecommendItem> items, StepConfig config);
}
