package com.ximad.prism.service;

import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry;
import com.ximad.prism.engine.PipelineNode;
import com.ximad.prism.plugin.IRankStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import com.ximad.prism.plugin.InferenceClient;
import com.ximad.prism.core.model.RecommendItem;
import java.util.*;

@Service
@RequiredArgsConstructor
public class RankService {
    private final PluginRegistry registry;

    public void multiObjectiveRank(RecContext ctx, PipelineNode node) {
        var step = node.steps().getFirst();
        String model = step.name();
        var client = registry.model(model);
        if (client != null) {
            PluginContext.run(ctx, PipelineStage.RANK, model, () -> predict(ctx, client));
            return;
        }
        var strategy = registry.get(PipelineStage.RANK, model, IRankStrategy.class);
        PluginContext.run(ctx, PipelineStage.RANK, model, () -> strategy.rank(ctx, step));
    }

    private void predict(RecContext ctx, InferenceClient client) {
        var items = ctx.getCandidates();
        if (items.isEmpty()) return;
        var rows = items.stream().map(item -> {
            var features = new HashMap<>(ctx.getRequestFeatures());
            features.putAll(item.getFeatures());
            return new InferenceClient.Row(item.getId(), item.getScore(), Collections.unmodifiableMap(features));
        }).toList();
        var scores = client.predict(rows);
        if (scores.size() != items.size() || scores.stream().anyMatch(v -> v == null || !Double.isFinite(v))) {
            throw new IllegalStateException("Invalid prediction batch");
        }
        for (int i = 0; i < items.size(); i++) items.get(i).setScore(scores.get(i));
        items.sort(Comparator.comparingDouble(RecommendItem::getScore).reversed());
    }
}
