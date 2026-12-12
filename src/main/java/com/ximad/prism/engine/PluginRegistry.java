package com.ximad.prism.engine;

import com.ximad.prism.plugin.*;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
public class PluginRegistry {
    public record Parameter(String type, Object defaultValue, Integer minimum) {}
    public record Descriptor(String name, PipelineStage type, String implementation,
                             Map<String, Parameter> parameters) {}

    private final Map<PipelineStage, Map<String, ?>> plugins = new EnumMap<>(PipelineStage.class);
    private final Map<String, InferenceClient> models;

    public PluginRegistry(Map<String, IExperimentStrategy> experiments, Map<String, IProfileStrategy> profiles,
                          Map<String, IRecallStrategy> recalls, Map<String, IFilterStrategy> filters,
                          Map<String, IRankStrategy> ranks, Map<String, IRerankStrategy> reranks,
                          Map<String, IHydrationStrategy> hydration, Map<String, IFeatureStrategy> features,
                          Map<String, IFusionStrategy> fusion, Map<String, InferenceClient> models) {
        this.models = Map.copyOf(models);
        var ranking = new HashMap<String, Object>(ranks);
        models.forEach((name, client) -> {
            if (ranking.putIfAbsent(name, client) != null) throw new IllegalArgumentException("Duplicate model: " + name);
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

    public Map<String, ?> plugins(PipelineStage stage) { return plugins.getOrDefault(stage, Map.of()); }
    public InferenceClient model(String name) { return models.get(name); }

    public <T> T get(PipelineStage stage, String name, Class<T> type) {
        return type.cast(plugins(stage).get(name));
    }

    public Map<String, Object> names() {
        Map<String, Object> result = new LinkedHashMap<>();
        plugins.forEach((type, entries) -> result.put(type.name().toLowerCase(Locale.ROOT), new TreeSet<>(entries.keySet())));
        return result;
    }

    public List<Descriptor> descriptors() {
        var result = new ArrayList<Descriptor>();
        plugins.forEach((stage, entries) -> new TreeMap<>(entries).forEach((name, plugin) ->
                result.add(new Descriptor(name, stage, models.containsKey(name) && stage == PipelineStage.RANK
                        ? "inference" : "strategy", schema(name, plugin)))));
        return result;
    }

    private Map<String, Parameter> schema(String name, Object plugin) {
        if (plugin instanceof Parameterized custom) return custom.schema();
        return switch (name) {
            case "HotRecall" -> integer("count", 50);
            case "CFRecall" -> integer("count", 40);
            case "NewItemRecall" -> integer("count", 30);
            case "TruncateRerank" -> integer("limit", 20);
            case "ExplorationRerank" -> integer("insert_pos", 4);
            case "MMoERank" -> Map.of("calibration", new Parameter("numberMap", Map.of(), null));
            case "RRF" -> integer("k", 60);
            case "CityFilter" -> Map.of("force_match", new Parameter("boolean", false, null));
            case "CrossDomainRecall" -> Map.of("target_biz", new Parameter("string", "HOUSE", null));
            case "BusinessRuleRerank" -> Map.of("boost_id", new Parameter("string", null, null));
            default -> Map.of();
        };
    }

    public interface Parameterized {
        Map<String, Parameter> schema();
    }

    private Map<String, Parameter> integer(String key, int fallback) {
        return Map.of(key, new Parameter("integer", fallback, 0));
    }

    void validateParams(PipelineStage type, String name, Map<String, Object> params, String path) {
        var plugin = plugins(type).get(name);
        var parameters = schema(name, plugin);
        if (plugin instanceof Parameterized || !parameters.isEmpty()) {
            for (String key : params.keySet()) {
                if (!parameters.containsKey(key)) throw new ScenarioValidator.InvalidConfig(path + ": unknown parameter " + key);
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
            if (!valid) throw new ScenarioValidator.InvalidConfig(path + ".params." + key + ": expected " + spec);
        });
    }
}
