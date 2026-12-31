package com.ximad.prism.builtin;

import com.ximad.prism.engine.PluginRegistry.Parameter;
import com.ximad.prism.engine.PluginRegistry.Parameterized;
import com.ximad.prism.plugin.IFusionStrategy;

import java.util.List;
import java.util.Map;

public final class BuiltinFusions {
    private BuiltinFusions() {}

    public static IFusionStrategy maxScore() {
        return (hits, params) -> hits.stream().mapToDouble(h -> h.item().getScore()).max().orElseThrow();
    }

    public static IFusionStrategy weightedScore() {
        return (hits, params) -> hits.stream().mapToDouble(h -> h.weight() * h.item().getScore()).sum();
    }

    public static IFusionStrategy rrf() {
        final class Rrf implements IFusionStrategy, Parameterized {
            @Override
            public Map<String, Parameter> schema() {
                return Map.of("k", Parameter.integer(60, 0));
            }

            @Override
            public double score(List<Hit> hits, Map<String, Object> params) {
                int k = (int) params.getOrDefault("k", 60);
                return hits.stream().mapToDouble(h -> h.weight() / (k + (double) h.position())).sum();
            }
        }
        return new Rrf();
    }
}
