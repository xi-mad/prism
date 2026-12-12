package com.ximad.prism.plugin;

import com.ximad.prism.core.model.RecommendItem;
import java.util.List;
import java.util.Map;

@FunctionalInterface
public interface IFusionStrategy {
    record Hit(String channel, int position, double weight, RecommendItem item) {}
    double score(List<Hit> hits, Map<String, Object> params);
}
