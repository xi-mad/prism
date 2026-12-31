package com.ximad.prism.core.context;

import com.ximad.prism.config.ScenarioConfig.ExperimentDef;
import com.ximad.prism.core.model.ExpConfig;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.core.model.UserProfile;
import com.ximad.prism.plugin.IFusionStrategy.Hit;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class RecContext {
    public record FeatureKey(String plugin, Map<String, Object> params) {}

    private final RecRequest request;
    private final ProcessTrace trace;
    private final long startTime;
    private final Map<FeatureKey, Map<String, Object>> featureCache;
    private final Map<String, Object> loadedFeatures = new LinkedHashMap<>();
    private final Map<String, Object> requestFeatures = new ConcurrentHashMap<>();
    private final Map<RecommendItem, Hit> hits = new IdentityHashMap<>();

    private ExpConfig expConfig;
    private UserProfile userProfile;
    private List<String> exposureHistory = new ArrayList<>();
    private List<ExperimentDef> experiments = List.of();
    private volatile List<RecommendItem> candidates = new ArrayList<>();

    public RecContext(RecRequest request) {
        this(request, new ConcurrentHashMap<>());
    }

    private RecContext(RecRequest request, Map<FeatureKey, Map<String, Object>> cache) {
        this.request = request;
        this.trace = new ProcessTrace();
        this.startTime = System.currentTimeMillis();
        this.featureCache = cache;
    }

    public RecRequest getRequest() { return request; }
    public ProcessTrace getTrace() { return trace; }
    public long getStartTime() { return startTime; }
    public ExpConfig getExpConfig() { return expConfig; }
    public void setExpConfig(ExpConfig expConfig) { this.expConfig = expConfig; }
    public UserProfile getUserProfile() { return userProfile; }
    public void setUserProfile(UserProfile userProfile) { this.userProfile = userProfile; }
    public List<String> getExposureHistory() { return exposureHistory; }
    public void setExposureHistory(List<String> exposureHistory) { this.exposureHistory = exposureHistory; }
    public List<ExperimentDef> getExperiments() { return experiments; }
    public void setExperiments(List<ExperimentDef> experiments) { this.experiments = experiments; }
    public List<RecommendItem> getCandidates() { return candidates; }
    public void setCandidates(List<RecommendItem> candidates) { this.candidates = candidates; }
    public Map<String, Object> getLoadedFeatures() { return loadedFeatures; }
    public Map<String, Object> getRequestFeatures() { return requestFeatures; }
    public Map<RecommendItem, Hit> getHits() { return hits; }
    public Map<FeatureKey, Map<String, Object>> getFeatureCache() { return featureCache; }

    public Map<String, String> assignments() {
        return expConfig == null ? Map.of() : expConfig.getExperimentAssignments();
    }

    public RecContext fork() {
        var child = new RecContext(request, featureCache);
        child.experiments = experiments;
        if (expConfig != null) {
            child.expConfig = new ExpConfig(expConfig.getRankModelId(), expConfig.isEnableExploration(),
                    new HashMap<>(expConfig.getBizWeights()), new HashMap<>(assignments()));
        }
        if (userProfile != null) {
            var p = userProfile;
            child.userProfile = new UserProfile(
                    p.getInterests() == null ? null : new ArrayList<>(p.getInterests()),
                    p.getVector() == null ? null : p.getVector().clone(),
                    p.getNegativeFeedback() == null ? null : new HashSet<>(p.getNegativeFeedback()),
                    p.getIntents() == null ? null : new HashSet<>(p.getIntents()),
                    p.getLocation());
        }
        child.exposureHistory = new ArrayList<>(exposureHistory);
        child.requestFeatures.putAll(requestFeatures);
        return child;
    }
}
