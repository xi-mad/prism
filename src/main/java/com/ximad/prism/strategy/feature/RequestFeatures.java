package com.ximad.prism.strategy.feature;

import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.plugin.IFeatureStrategy;
import org.springframework.stereotype.Component;
import java.util.Map;

@Component("RequestFeatures")
public class RequestFeatures implements IFeatureStrategy {
    public Map<String, Object> load(RecRequest request, Map<String, Object> params) {
        return Map.of("hasCity", request.cityId() == null ? 0 : 1);
    }
}
