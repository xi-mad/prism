package com.ximad.prism.plugin;

import java.util.List;
import java.util.Map;

/** One finite prediction per row in input order. */
@FunctionalInterface
public interface InferenceClient {
    record Row(String id, double score, Map<String, Object> features) {}
    List<Double> predict(List<Row> batch);
}
