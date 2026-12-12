package com.ximad.prism.strategy.fusion;

import com.ximad.prism.plugin.IFusionStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FusionStrategies {
    @Bean("MaxScore")
    IFusionStrategy maximum() {
        return (hits, params) -> hits.stream().mapToDouble(h -> h.item().getScore()).max().orElseThrow();
    }

    @Bean("WeightedScore")
    IFusionStrategy weighted() {
        return (hits, params) -> hits.stream().mapToDouble(h -> h.weight() * h.item().getScore()).sum();
    }

    @Bean("RRF")
    IFusionStrategy reciprocalRank() {
        return (hits, params) -> {
            int k = (int) params.getOrDefault("k", 60);
            return hits.stream().mapToDouble(h -> h.weight() / (k + (double) h.position())).sum();
        };
    }
}
