package com.ximad.prism.engine;

import com.ximad.prism.config.ScenarioConfig;
import com.ximad.prism.config.ScenarioConfig.ExperimentDef;
import com.ximad.prism.config.ScenarioConfig.NodeConfig;
import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.engine.ExecutionPlan.PipelineNode;
import com.ximad.prism.plugin.IPipelineInterceptor;

import java.util.*;

import static com.ximad.prism.engine.PipelineStage.*;

public class PipelineCompiler {
    private final PluginRegistry registry;
    private final Map<String, IPipelineInterceptor> hooks;

    public static class InvalidConfig extends IllegalArgumentException {
        public InvalidConfig(String message) { super(message); }
    }

    public PipelineCompiler(PluginRegistry registry, Map<String, IPipelineInterceptor> hooks) {
        this.registry = registry;
        this.hooks = Map.copyOf(hooks);
    }

    public ExecutionPlan compile(ScenarioConfig config) {
        var variants = validateHeader(config);
        List<IPipelineInterceptor> active = config.interceptors() == null ? List.of()
                : config.interceptors().stream()
                        .map(hooks::get)
                        .sorted(Comparator.comparingInt(IPipelineInterceptor::order))
                        .toList();
        require(config.pipeline() != null && !config.pipeline().isEmpty(), "pipeline cannot be empty");
        var ids = new HashSet<String>();
        var nodes = config.pipeline().stream().map(n -> compileNode(n, config, variants, ids, false)).toList();
        boolean assigned = false;
        for (var node : nodes) {
            if (node.when() != null || node.children().stream().anyMatch(child -> child.when() != null)) {
                require(assigned, node.id() + ": when requires a preceding unconditional experiment node");
            }
            if (node.stage() == EXPERIMENT && node.when() == null) assigned = true;
        }
        if (nodes.stream().anyMatch(n -> n.stage() == FUSION)) {
            require(config.interceptors() == null || !config.interceptors().contains("Deduplication"),
                    "Use fusion without Deduplication to preserve channel scores");
        }
        return new ExecutionPlan(nodes, active, config.experiments());
    }

    private Map<String, Set<String>> validateHeader(ScenarioConfig c) {
        require(c != null, "Missing configuration");
        if (c.timeouts() != null) {
            c.timeouts().forEach((name, ms) -> {
                require("default".equals(name) || Arrays.stream(PipelineStage.values())
                        .anyMatch(stage -> stage.name().equals(name)), "Unknown timeout: " + name);
                require(ms != null && ms > 0, "timeouts." + name + " must be positive");
            });
        }
        if (c.interceptors() != null) {
            Set<String> seen = new HashSet<>();
            for (String name : c.interceptors()) {
                require(name != null && hooks.containsKey(name), "Unknown interceptor: " + name);
                require(seen.add(name), "Duplicate interceptor: " + name);
            }
        }
        return validateExperiments(c.experiments());
    }

    private Map<String, Set<String>> validateExperiments(List<ExperimentDef> definitions) {
        Map<String, Set<String>> variants = new HashMap<>();
        if (definitions == null) return variants;
        for (var exp : definitions) {
            require(exp != null && present(exp.id()), "Missing experiments[].id");
            Set<String> names = new HashSet<>();
            require(variants.putIfAbsent(exp.id(), names) == null, "Duplicate experiment: " + exp.id());
            if (exp.groups() == null) continue;
            BitSet used = new BitSet(1000);
            for (var group : exp.groups()) {
                require(group != null && present(group.name()) && names.add(group.name()),
                        "Invalid or duplicate group in " + exp.id());
                String range = group.range();
                String error = "Invalid or overlapping range in " + exp.id() + ": " + range;
                require(range != null && range.matches("[0-9]{1,3} *- *[0-9]{1,3}"), error);
                String[] parts = range.split("-");
                int start = Integer.parseInt(parts[0].trim());
                int end = Integer.parseInt(parts[1].trim());
                require(start <= end && used.get(start, end + 1).isEmpty(), error);
                used.set(start, end + 1);
            }
        }
        return variants;
    }

    private PipelineNode compileNode(NodeConfig n, ScenarioConfig config, Map<String, Set<String>> variants,
                                     Set<String> ids, boolean child) {
        require(n != null && present(n.id()) && ids.add(n.id()),
                "Missing or duplicate pipeline node id: " + (n == null ? null : n.id()));
        String id = n.id();
        require(n.type() != null, id + ": missing type");
        PipelineStage type;
        try {
            type = PipelineStage.valueOf(n.type().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidConfig(id + ": unknown type " + n.type());
        }
        require(!child || Set.of(PROFILE, FEATURE, RECALL).contains(type),
                id + ": parallel children must be profile, feature or recall");
        require(n.timeoutMs() == null || n.timeoutMs() > 0, id + ": timeoutMs must be positive");
        require(n.limit() == null || (n.limit() >= 0 && Set.of(RECALL, FUSION, RANK, RERANK).contains(type)),
                id + ": invalid limit");
        var timeout = n.timeoutMs() == null ? timeout(config, type) : n.timeoutMs();
        if (n.when() != null) {
            var groups = variants.get(n.when().experiment());
            require(groups != null && (groups.contains(n.when().variant()) || "default".equals(n.when().variant())),
                    id + ": unknown experiment or variant");
        }
        if (type == PARALLEL) {
            require(n.nodes() != null && !n.nodes().isEmpty() && n.strategy() == null && n.steps() == null
                    && n.params() == null, id + ": parallel requires only nodes");
            var children = n.nodes().stream().map(c -> compileNode(c, config, variants, ids, true)).toList();
            require(children.stream().filter(c -> c.stage() == PROFILE).count() <= 1, id + ": multiple profile writers");
            return new PipelineNode(id, type, n.when(), timeout, null, List.of(), children);
        }
        require(n.nodes() == null && (n.strategy() != null ^ n.steps() != null)
                && (n.params() == null || n.strategy() != null), id + ": specify strategy or steps");
        var steps = n.strategy() == null ? n.steps() : List.of(new StepConfig(n.strategy(), 1.0, n.params()));
        require(!steps.isEmpty() && steps.stream().noneMatch(Objects::isNull), id + ": invalid steps");
        require(type != FUSION || steps.size() == 1, id + ": expected a single fusion strategy");
        require(type != RANK || steps.size() == 1, id + ": expected a single rank model");
        validateSteps(id, type, steps);
        return new PipelineNode(id, type, n.when(), timeout, n.limit(), steps, List.of());
    }

    private void validateSteps(String id, PipelineStage type, List<StepConfig> steps) {
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            String key = id + ".steps[" + i + "]";
            require(present(step.name()) && registry.plugins(type).containsKey(step.name()),
                    key + ": unknown " + type + " strategy " + step.name());
            require(Double.isFinite(step.weight()) && step.weight() >= 0, key + ".weight must be non-negative");
            registry.validateParams(type, step.name(), step.params(), key);
        }
    }

    private Integer timeout(ScenarioConfig c, PipelineStage stage) {
        var limits = c.timeouts();
        return limits == null ? null : limits.getOrDefault(stage.name(), limits.get("default"));
    }

    private static boolean present(String s) {
        return s != null && !s.isBlank();
    }

    public static void require(boolean valid, String message) {
        if (!valid) throw new InvalidConfig(message);
    }
}
