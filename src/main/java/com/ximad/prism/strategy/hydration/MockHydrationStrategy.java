package com.ximad.prism.strategy.hydration;

import com.ximad.prism.config.model.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.plugin.IHydrationStrategy;
import org.springframework.stereotype.Component;

import java.util.List;

@Component("MockHydration")
public class MockHydrationStrategy implements IHydrationStrategy {
    @Override
    public List<RecommendItem> hydrate(RecContext ctx, List<RecommendItem> items, StepConfig config) {
        // Exposure is recorded once by ExposureInterceptor after successful execution.
        return items;
    }
}
