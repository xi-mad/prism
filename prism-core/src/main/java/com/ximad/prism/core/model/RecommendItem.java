package com.ximad.prism.core.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RecommendItem {
    private final String id;
    private final String bizType;
    private double score;
    private final Map<String, Object> features = new HashMap<>();
    private final Map<String, Object> displayData = new HashMap<>();
    private final List<Reason> reasons = new ArrayList<>();

    public RecommendItem(String id, String bizType) {
        this.id = id;
        this.bizType = bizType;
    }

    public String getId() { return id; }
    public String getBizType() { return bizType; }
    public double getScore() { return score; }
    public void setScore(double score) { this.score = score; }
    public Map<String, Object> getFeatures() { return features; }
    public Map<String, Object> getDisplayData() { return displayData; }
    public List<Reason> getReasons() { return reasons; }

    public void addReason(String type, String text) {
        this.reasons.add(new Reason(type, text));
    }
}
