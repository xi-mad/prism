package com.ximad.prism.core.model;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class UserProfile {
    private List<String> interests;
    private float[] vector;
    private Set<String> negativeFeedback = new HashSet<>();
    private Set<String> intents = new HashSet<>();
    private String location;

    public UserProfile() {}

    public UserProfile(List<String> interests, Set<String> negativeFeedback) {
        this.interests = interests;
        this.negativeFeedback = negativeFeedback;
    }

    public UserProfile(List<String> interests, float[] vector, Set<String> negativeFeedback,
                       Set<String> intents, String location) {
        this.interests = interests;
        this.vector = vector;
        this.negativeFeedback = negativeFeedback;
        this.intents = intents;
        this.location = location;
    }

    public List<String> getInterests() { return interests; }
    public void setInterests(List<String> interests) { this.interests = interests; }
    public float[] getVector() { return vector; }
    public void setVector(float[] vector) { this.vector = vector; }
    public Set<String> getNegativeFeedback() { return negativeFeedback; }
    public void setNegativeFeedback(Set<String> negativeFeedback) { this.negativeFeedback = negativeFeedback; }
    public Set<String> getIntents() { return intents; }
    public void setIntents(Set<String> intents) { this.intents = intents; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }

    public boolean hasIntent(String intent) {
        return intents != null && intents.contains(intent);
    }
}
