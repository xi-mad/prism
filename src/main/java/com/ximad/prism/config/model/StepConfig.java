package com.ximad.prism.config.model;

import java.util.*;

/** A published step is shared by many requests. Freeze nested YAML/JSON parameters too. */
public record StepConfig(String name, Double weight, Map<String, Object> params) {
    public StepConfig {
        if (weight == null) weight = 1.0;
        if (params == null) params = Map.of();
        else {
            var copy = new LinkedHashMap<String, Object>();
            params.forEach((key, value) -> copy.put(key, freeze(value)));
            params = Collections.unmodifiableMap(copy);
        }
    }

    private static Object freeze(Object value) {
        return switch (value) {
            case Map<?, ?> map -> {
                var copy = new LinkedHashMap<Object, Object>();
                map.forEach((k, v) -> copy.put(k, freeze(v)));
                yield Collections.unmodifiableMap(copy);
            }
            case List<?> list -> list.stream().map(StepConfig::freeze).toList();
            case null, default -> value;
        };
    }
}
