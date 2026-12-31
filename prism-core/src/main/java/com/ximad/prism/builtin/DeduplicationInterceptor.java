package com.ximad.prism.builtin;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.plugin.IPipelineInterceptor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DeduplicationInterceptor implements IPipelineInterceptor {
    @Override
    public int order() { return 100; }

    @Override
    public void postExecute(PipelineStage stage, RecContext ctx) {
        if (stage != PipelineStage.RECALL) return;
        List<RecommendItem> rawItems = ctx.getCandidates();
        if (rawItems == null || rawItems.isEmpty()) return;

        Map<String, RecommendItem> merged = new LinkedHashMap<>();
        for (RecommendItem item : rawItems) {
            merged.merge(item.getId(), item, (existing, replacement) -> {
                existing.getReasons().addAll(replacement.getReasons());
                existing.setScore(Math.max(existing.getScore(), replacement.getScore()));
                existing.getFeatures().putAll(replacement.getFeatures());
                return existing;
            });
        }
        ctx.setCandidates(new ArrayList<>(merged.values()));
    }
}
