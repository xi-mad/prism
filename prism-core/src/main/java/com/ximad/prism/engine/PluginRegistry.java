package com.ximad.prism.engine;

import com.ximad.prism.plugin.*;

import java.util.*;

public class PluginRegistry {
    public record Parameter(String type, Object defaultValue, Integer minimum) {
        public static Parameter integer(int defaultValue, Integer minimum) {
            return new Parameter("integer", defaultValue, minimum);
        }
        public static Parameter bool(boolean defaultValue) {
            return new Parameter("boolean", defaultValue, null);
        }
        public static Parameter string(String defaultValue) {
            return new Parameter("string", defaultValue, null);
        }
        public static Parameter numberMap() {
            return new Parameter("numberMap", Map.of(), null);
        }
    }

    public record Descriptor(String name, PipelineStage type, String implementation,
                             Map<String, Parameter> parameters) {}

    public interface Parameterized {
        Map<String, Parameter> schema();
    }

    private final Map<PipelineStage, Map<String, ?>> plugins = new EnumMap<>(PipelineStage.class);
    private final Map<String, InferenceClient> models;

    public PluginRegistry(
            Map<String, IExperimentStrategy> experiments,
            Map<String, IProfileStrategy> profiles,
            Map<String, IRecallStrategy> recalls,
            Map<String, IFilterStrategy> filters,
            Map<String, IRankStrategy> ranks,
            Map<String, IRerankStrategy> reranks,
            Map<String, IHydrationStrategy> hydration,
            Map<String, IFeatureStrategy> features,
            Map<String, IFusionStrategy> fusion,
            Map<String, InferenceClient> models
    ) {
        this.models = Map.copyOf(models);
        var ranking = new HashMap<String, Object>(ranks);
        models.forEach((name, client) -> {
            if (ranking.putIfAbsent(name, client) != null) {
                throw new IllegalArgumentException("Duplicate model: " + name);
            }
        });
        plugins.put(PipelineStage.EXPERIMENT, Map.copyOf(experiments));
        plugins.put(PipelineStage.PROFILE, Map.copyOf(profiles));
        plugins.put(PipelineStage.RECALL, Map.copyOf(recalls));
        plugins.put(PipelineStage.FILTER, Map.copyOf(filters));
        plugins.put(PipelineStage.RANK, Map.copyOf(ranking));
        plugins.put(PipelineStage.RERANK, Map.copyOf(reranks));
        plugins.put(PipelineStage.HYDRATION, Map.copyOf(hydration));
        plugins.put(PipelineStage.FEATURE, Map.copyOf(features));
        plugins.put(PipelineStage.FUSION, Map.copyOf(fusion));
    }

    public Map<String, ?> plugins(PipelineStage stage) {
        return plugins.getOrDefault(stage, Map.of());
    }

    public InferenceClient model(String name) {
        return models.get(name);
    }

    public <T> T get(PipelineStage stage, String name, Class<T> type) {
        return type.cast(plugins(stage).get(name));
    }

    public Map<String, Object> names() {
        Map<String, Object> result = new LinkedHashMap<>();
        plugins.forEach((type, entries) ->
                result.put(type.name().toLowerCase(Locale.ROOT), new TreeSet<>(entries.keySet())));
        return result;
    }

    public List<Descriptor> descriptors() {
        var result = new ArrayList<Descriptor>();
        plugins.forEach((stage, entries) -> new TreeMap<>(entries).forEach((name, plugin) ->
                result.add(new Descriptor(name, stage,
                        models.containsKey(name) && stage == PipelineStage.RANK ? "inference" : "strategy",
                        schema(plugin)))));
        return result;
    }

    private Map<String, Parameter> schema(Object plugin) {
        return plugin instanceof Parameterized custom ? custom.schema() : Map.of();
    }

    void validateParams(PipelineStage type, String name, Map<String, Object> params, String path) {
        var plugin = plugins(type).get(name);
        var parameters = schema(plugin);
        if (plugin instanceof Parameterized || !parameters.isEmpty()) {
            for (String key : params.keySet()) {
                if (!parameters.containsKey(key)) {
                    throw new PipelineCompiler.InvalidConfig(path + ": unknown parameter " + key);
                }
            }
        }
        parameters.forEach((key, spec) -> {
            if (!params.containsKey(key)) return;
            Object value = params.get(key);
            boolean valid = switch (spec.type()) {
                case "integer" -> value instanceof Integer n && (spec.minimum() == null || n >= spec.minimum());
                case "boolean" -> value instanceof Boolean;
                case "string" -> value instanceof String;
                case "numberMap" -> value instanceof Map<?, ?> m && m.values().stream()
                        .allMatch(v -> v instanceof Number n && Double.isFinite(n.doubleValue()));
                case "number" -> value instanceof Number n && Double.isFinite(n.doubleValue());
                default -> false;
            };
            if (!valid) {
                throw new PipelineCompiler.InvalidConfig(path + ".params." + key + ": expected " + spec);
            }
        });
    }
}
