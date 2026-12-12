package com.ximad.prism.engine;

import com.ximad.prism.config.model.*;
import com.ximad.prism.plugin.IPipelineInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.stereotype.Component;
import java.util.*;

import static com.ximad.prism.engine.PipelineStage.*;
import static com.ximad.prism.engine.ScenarioValidator.require;

@Component
@RequiredArgsConstructor
public class PipelineCompiler {
    private final Map<String, IPipelineInterceptor> hooks;
    private final ScenarioValidator validator;

    public ExecutionPlan compile(ScenarioConfig config) {
        var variants = validator.validate(config, hooks.keySet());
        List<IPipelineInterceptor> active = config.interceptors() == null ? List.of()
                : config.interceptors().stream().map(hooks::get).sorted(AnnotationAwareOrderComparator.INSTANCE).toList();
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

    private PipelineNode compileNode(NodeConfig n, ScenarioConfig config, Map<String, Set<String>> variants,
                                     Set<String> ids, boolean child) {
        require(n != null && n.id() != null && !n.id().isBlank() && ids.add(n.id()),
                "Missing or duplicate pipeline node id: " + (n == null ? null : n.id()));
        String id = n.id();
        require(n.type() != null, id + ": missing type");
        PipelineStage type;
        try {
            type = PipelineStage.valueOf(n.type().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ScenarioValidator.InvalidConfig(id + ": unknown type " + n.type());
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
            require(n.nodes() != null && !n.nodes().isEmpty() && n.strategy() == null && n.steps() == null &&
                    n.params() == null, id + ": parallel requires only nodes");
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
        validator.validateSteps(id, type, steps);
        return new PipelineNode(id, type, n.when(), timeout, n.limit(), steps, List.of());
    }

    private Integer timeout(ScenarioConfig c, PipelineStage stage) {
        var limits = c.timeouts();
        return limits == null ? null : limits.getOrDefault(stage.name(), limits.get("default"));
    }
}
