package com.ximad.prism.engine;

import com.ximad.prism.config.model.*;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@RequiredArgsConstructor
public class ScenarioValidator {
    private final PluginRegistry registry;

    public static class InvalidConfig extends IllegalArgumentException {
        InvalidConfig(String message) { super(message); }
    }

    Map<String, Set<String>> validate(ScenarioConfig c, Set<String> interceptors) {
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
                require(name != null && interceptors.contains(name), "Unknown interceptor: " + name);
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

    void validateSteps(String id, PipelineStage type, List<StepConfig> steps) {
        for (int i = 0; i < steps.size(); i++) {
            var step = steps.get(i);
            String key = id + ".steps[" + i + "]";
            require(present(step.name()) && registry.plugins(type).containsKey(step.name()),
                    key + ": unknown " + type + " strategy " + step.name());
            require(Double.isFinite(step.weight()) && step.weight() >= 0, key + ".weight must be non-negative");
            registry.validateParams(type, step.name(), step.params(), key);
        }
    }

    private static boolean present(String s) { return s != null && !s.isBlank(); }

    static void require(boolean valid, String message) {
        if (!valid) throw new InvalidConfig(message);
    }
}
