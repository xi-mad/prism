package com.ximad.prism.core.context;

import com.ximad.prism.plugin.IFusionStrategy.Hit;
import com.ximad.prism.config.model.ExperimentDef;
import com.ximad.prism.core.model.ExpConfig;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.core.model.UserProfile;
import lombok.Data;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Context request holder, designed to be used with ScopedValue.
 */
@Data
public class RecContext {
    private final RecRequest request;
    private final ProcessTrace trace;
    private final long startTime;
    
    // 1. Experiment Config
    private ExpConfig expConfig;
    
    // 2. User Profile
    private UserProfile userProfile;
    
    // 3. Exposure History (IDs already shown to user)
    private List<String> exposureHistory = new ArrayList<>();
    
    // 3. Performance Log
    private final Map<String, Long> performanceLog = new ConcurrentHashMap<>();


    private List<ExperimentDef> experiments = List.of();

    // Candidates list
    private volatile List<RecommendItem> candidates = new ArrayList<>();

    public RecContext(RecRequest request) {
        this(request, new ConcurrentHashMap<>());
    }

    private RecContext(RecRequest request, Map<FeatureKey, Map<String, Object>> cache) {
        this.featureCache = cache;
        this.request = request;
        this.trace = new ProcessTrace();
        this.startTime = System.currentTimeMillis();
    }

    public Map<String, String> assignments() {
        return expConfig == null ? Map.of() : expConfig.getExperimentAssignments();
    }

    private final Map<String, Object> loadedFeatures = new LinkedHashMap<>();
    private final Map<String, Object> requestFeatures = new ConcurrentHashMap<>();
    private final Map<RecommendItem, Hit> hits = new IdentityHashMap<>();
    public record FeatureKey(String plugin, Map<String, Object> params) {}
    private final Map<FeatureKey, Map<String, Object>> featureCache;

    public RecContext fork() {
        var child = new RecContext(request, featureCache);
        child.experiments = experiments;
        if (expConfig != null) {
            child.expConfig = new ExpConfig(expConfig.getRankModelId(), expConfig.isEnableExploration(),
                    new HashMap<>(expConfig.getBizWeights()), new HashMap<>(assignments()));
        }
        if (userProfile != null) {
            var p = userProfile;
            child.userProfile = new UserProfile(p.getInterests() == null ? null : new ArrayList<>(p.getInterests()),
                    p.getVector() == null ? null : p.getVector().clone(),
                    p.getNegativeFeedback() == null ? null : new HashSet<>(p.getNegativeFeedback()),
                    p.getIntents() == null ? null : new HashSet<>(p.getIntents()), p.getLocation());
        }
        child.exposureHistory = new ArrayList<>(exposureHistory);
        child.requestFeatures.putAll(requestFeatures);
        return child;
    }
}
