package com.ximad.prism.service;

import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.plugin.IFeatureStrategy;
import com.ximad.prism.plugin.IFusionStrategy;
import com.ximad.prism.plugin.IFusionStrategy.Hit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class EnrichmentService {
    private final PluginRegistry registry;

    public void load(RecContext ctx, PipelineNode node) {
        for (var step : node.steps()) {
            var loader = registry.get(node.stage(), step.name(), IFeatureStrategy.class);
            PluginContext.run(ctx, node.stage(), step.name(), () -> {
                var key = new RecContext.FeatureKey(step.name(), step.params());
                var values = ctx.getFeatureCache().computeIfAbsent(key,
                        k -> Map.copyOf(loader.load(ctx.getRequest(), k.params())));
                ctx.getLoadedFeatures().putAll(values);
                ctx.getRequestFeatures().putAll(values);
            });
        }
    }

    public void fuse(RecContext ctx, PipelineNode node) {
        var step = node.steps().getFirst();
        var fusion = registry.get(node.stage(), step.name(), IFusionStrategy.class);
        ctx.setCandidates(PluginContext.execute(ctx, node.stage(), step.name(), () -> {
            var groups = new LinkedHashMap<String, List<Hit>>();
            int position = 0;
            for (var item : ctx.getCandidates()) {
                var hit = ctx.getHits().getOrDefault(item, new Hit("input", ++position, 1, item));
                groups.computeIfAbsent(item.getId(), _ -> new ArrayList<>()).add(hit);
            }
            var merged = new ArrayList<RecommendItem>();
            for (var hits : groups.values()) {
                double score = fusion.score(hits, step.params());
                if (!Double.isFinite(score)) throw new IllegalStateException("Non-finite fusion score");
                var first = hits.getFirst().item();
                for (var hit : hits.subList(1, hits.size())) {
                    first.getReasons().addAll(hit.item().getReasons());
                    hit.item().getFeatures().forEach(first.getFeatures()::putIfAbsent);
                }
                first.setScore(score);
                merged.add(first);
            }
            merged.sort(Comparator.comparingDouble(RecommendItem::getScore).reversed());
            ctx.getHits().clear();
            return merged;
        }));
    }
}
