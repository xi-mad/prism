package com.ximad.prism.config;

import java.util.*;

public record ScenarioConfig(
        String scenarioId,
        List<ExperimentDef> experiments,
        List<String> interceptors,
        Map<String, Integer> timeouts,
        List<NodeConfig> pipeline
) {
    /** A leaf uses strategy or steps. A parallel group uses nodes. */
    public record NodeConfig(
            String id,
            String type,
            String strategy,
            Map<String, Object> params,
            List<StepConfig> steps,
            WhenCondition when,
            Integer timeoutMs,
            Integer limit,
            List<NodeConfig> nodes
    ) {}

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

    public record WhenCondition(String experiment, String variant) {
        public boolean matches(Map<String, String> assignments) {
            return variant.equals(assignments.get(experiment));
        }
    }

    public record ExperimentDef(String id, List<Variant> groups) {
        public ExperimentDef {
            if (groups != null) groups = List.copyOf(groups);
        }

        public record Variant(String name, String range) {
            public boolean isInRange(int bucket) {
                if (range == null || !range.contains("-")) return false;
                String[] parts = range.split("-");
                int start = Integer.parseInt(parts[0].trim());
                int end = Integer.parseInt(parts[1].trim());
                return bucket >= start && bucket <= end;
            }
        }
    }
}
