package com.ximad.prism.core.context;

import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.engine.PipelineStage;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class PluginContext {
    public static final ScopedValue<String> CURRENT_PLUGIN_NAME = ScopedValue.newInstance();

    private PluginContext() {}

    public static void run(RecContext ctx, PipelineStage stage, String name, Runnable task) {
        execute(ctx, stage, name, () -> {
            task.run();
            return ctx.getCandidates();
        });
    }

    public static List<RecommendItem> execute(RecContext ctx, PipelineStage stage, String name,
                                               Supplier<List<RecommendItem>> task) {
        long start = System.nanoTime();
        int count = 0;
        try {
            var items = ScopedValue.where(CURRENT_PLUGIN_NAME, name).call(task::get);
            count = Objects.requireNonNull(items, "Plugin returned null: " + name).size();
            return items;
        } catch (RuntimeException e) {
            var metrics = ctx.getTrace().current(stage);
            if (metrics != null) metrics.getOrCreatePlugin(name).setStatus(ExecutionStatus.FAILED);
            throw e;
        } finally {
            ctx.getTrace().recordPlugin(stage, name, (System.nanoTime() - start) / 1_000_000, count);
        }
    }
}
