package com.ximad.prism.plugin;

import com.ximad.prism.core.model.RecRequest;
import java.util.Map;

@FunctionalInterface
public interface IFeatureStrategy {
    Map<String, Object> load(RecRequest request, Map<String, Object> params);
}
