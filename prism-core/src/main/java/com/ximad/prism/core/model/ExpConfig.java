package com.ximad.prism.core.model;

import java.util.HashMap;
import java.util.Map;

public class ExpConfig {
    private String rankModelId;
    private boolean enableExploration;
    private Map<String, Double> bizWeights = new HashMap<>();
    private Map<String, String> experimentAssignments = new HashMap<>();

    public ExpConfig() {}

    public ExpConfig(String rankModelId, boolean enableExploration,
                     Map<String, Double> bizWeights, Map<String, String> experimentAssignments) {
        this.rankModelId = rankModelId;
        this.enableExploration = enableExploration;
        this.bizWeights = bizWeights;
        this.experimentAssignments = experimentAssignments;
    }

    public String getRankModelId() { return rankModelId; }
    public void setRankModelId(String rankModelId) { this.rankModelId = rankModelId; }
    public boolean isEnableExploration() { return enableExploration; }
    public void setEnableExploration(boolean enableExploration) { this.enableExploration = enableExploration; }
    public Map<String, Double> getBizWeights() { return bizWeights; }
    public void setBizWeights(Map<String, Double> bizWeights) { this.bizWeights = bizWeights; }
    public Map<String, String> getExperimentAssignments() { return experimentAssignments; }
    public void setExperimentAssignments(Map<String, String> experimentAssignments) { this.experimentAssignments = experimentAssignments; }

    public String getVariant(String experimentId) {
        return experimentAssignments.getOrDefault(experimentId, "default");
    }

    public void assignVariant(String experimentId, String variant) {
        experimentAssignments.put(experimentId, variant);
    }
}
