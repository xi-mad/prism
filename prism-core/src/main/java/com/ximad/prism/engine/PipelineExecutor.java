package com.ximad.prism.engine;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.PluginContext;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionPlan.PipelineNode;
import com.ximad.prism.plugin.*;
import com.ximad.prism.plugin.IFusionStrategy.Hit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.StructuredTaskScope;

import static com.ximad.prism.engine.ExecutionStatus.*;
import static com.ximad.prism.engine.PipelineStage.*;

public class PipelineExecutor {
    private static final Logger log = LoggerFactory.getLogger(PipelineExecutor.class);

    private final PluginRegistry registry;
    private final PipelineMetrics metrics;

    public PipelineExecutor(PluginRegistry registry, PipelineMetrics metrics) {
        this.registry = registry;
        this.metrics = metrics;
    }

    public List<RecommendItem> execute(RecContext ctx, ExecutionPlan plan) {
        ctx.setExperiments(plan.experiments());
        for (var node : plan.nodes()) runNode(ctx, node, plan.interceptors());
        plan.interceptors().forEach(h -> h.onSuccess(ctx));
        return ctx.getCandidates();
    }

    private void runNode(RecContext ctx, PipelineNode node, List<IPipelineInterceptor> hooks) {
        var stage = node.stage();
        var trace = ctx.getTrace();
        long start = System.nanoTime();
        trace.startStage(node.id(), stage, ctx.getCandidates().size());
        var current = trace.current(stage);
        try {
            if (node.when() != null && !node.when().matches(ctx.assignments())) {
                current.setStatus(SKIPPED);
                return;
            }
            hooks.forEach(h -> h.preExecute(stage, ctx));
            if (node.timeoutMs() == null) {
                executeStage(node, ctx, hooks);
            } else {
                try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.awaitAllSuccessfulOrThrow(),
                        cfg -> cfg.withTimeout(Duration.ofMillis(node.timeoutMs())))) {
                    scope.fork(() -> executeStage(node, ctx, hooks));
                    scope.join();
                }
            }
            hooks.forEach(h -> h.postExecute(stage, ctx));
            if (ctx.getRequest().debugMode() && stage != PARALLEL) explain(ctx, node);
            if (node.limit() != null && ctx.getCandidates().size() > node.limit()) {
                ctx.setCandidates(new ArrayList<>(ctx.getCandidates().subList(0, node.limit())));
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof StageFailure failure) {
                    current.setStatus(failure.status);
                    throw failure;
                }
            }
            current.setStatus(e instanceof StructuredTaskScope.TimeoutException ? TIMEOUT : FAILED);
            throw new StageFailure(node, current.getStatus(), e);
        } finally {
            trace.finishStage(stage, ctx.getCandidates());
            metrics.record(stage.name(), current.getStatus(), start);
        }
    }

    private void explain(RecContext ctx, PipelineNode node) {
        int pos = 0;
        for (var item : ctx.getCandidates()) {
            pos++;
            var hit = ctx.getHits().get(item);
            String detail = node.stage() == RECALL && hit != null ? hit.channel() + "#" + hit.position()
                    : node.steps().getFirst().name();
            String action = node.limit() != null && pos > node.limit() ? "TRUNCATED" : node.stage().name();
            ctx.getTrace().decision(node.id(), item, action, pos, detail);
        }
    }

    private void executeStage(PipelineNode node, RecContext ctx, List<IPipelineInterceptor> hooks) {
        switch (node.stage()) {
            case EXPERIMENT -> {
                for (var step : node.steps()) {
                    var strategy = registry.get(EXPERIMENT, step.name(), IExperimentStrategy.class);
                    PluginContext.run(ctx, EXPERIMENT, step.name(), () -> strategy.shunt(ctx, step));
                }
            }
            case PROFILE -> {
                for (var step : node.steps()) {
                    var strategy = registry.get(PROFILE, step.name(), IProfileStrategy.class);
                    PluginContext.run(ctx, PROFILE, step.name(), () -> strategy.load(ctx, step));
                }
            }
            case RECALL -> parallelRecall(ctx, node);
            case FILTER -> applyFilters(ctx, node);
            case RANK -> rank(ctx, node);
            case RERANK -> transform(ctx, node, IRerankStrategy.class, (s, items, step) -> s.process(ctx, items, step));
            case HYDRATION -> transform(ctx, node, IHydrationStrategy.class, (s, items, step) -> s.hydrate(ctx, items, step));
            case FEATURE -> loadFeatures(ctx, node);
            case FUSION -> fuse(ctx, node);
            case PARALLEL -> parallel(node, ctx, hooks);
        }
    }

    @FunctionalInterface
    private interface CandidateTransform<S> {
        List<RecommendItem> apply(S strategy, List<RecommendItem> items, StepConfig step);
    }

    private <S> void transform(RecContext ctx, PipelineNode node, Class<S> type, CandidateTransform<S> fn) {
        var items = ctx.getCandidates();
        if (items == null || items.isEmpty()) return;
        for (var step : node.steps()) {
            var strategy = registry.get(node.stage(), step.name(), type);
            var next = PluginContext.execute(ctx, node.stage(), step.name(),
                    () -> fn.apply(strategy, ctx.getCandidates(), step));
            ctx.setCandidates(next);
        }
    }

    private void parallelRecall(RecContext ctx, PipelineNode node) {
        var steps = node.steps();
        if (steps.isEmpty()) return;
        record Channel(StepConfig step, StructuredTaskScope.Subtask<List<RecommendItem>> task) {}
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.awaitAll())) {
            var channels = new ArrayList<Channel>();
            for (var step : steps) {
                channels.add(new Channel(step, scope.fork(() -> PluginContext.execute(ctx, RECALL, step.name(),
                        () -> List.copyOf(registry.get(RECALL, step.name(), IRecallStrategy.class).recall(ctx, step))))));
            }
            scope.join();

            ctx.getHits().clear();
            var collected = new ArrayList<RecommendItem>();
            int failed = 0;
            for (var channel : channels) {
                var task = channel.task();
                if (task.state() == StructuredTaskScope.Subtask.State.SUCCESS) {
                    int position = 0;
                    for (var item : task.get()) {
                        var hit = new Hit(channel.step().name(), ++position, channel.step().weight(), item);
                        ctx.getHits().put(item, hit);
                        collected.add(item);
                    }
                } else {
                    failed++;
                    log.warn("Recall channel {} failed", channel.step().name(), task.exception());
                }
            }
            if (failed == channels.size()) throw new IllegalStateException("All recall channels failed");
            if (failed > 0) {
                var stageMetrics = ctx.getTrace().current(RECALL);
                if (stageMetrics != null) stageMetrics.setStatus(PARTIAL);
            }
            ctx.setCandidates(collected);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Recall interrupted", e);
        }
    }

    private void applyFilters(RecContext ctx, PipelineNode node) {
        var items = ctx.getCandidates();
        if (items == null || items.isEmpty()) return;
        for (var step : node.steps()) {
            var strategy = registry.get(FILTER, step.name(), IFilterStrategy.class);
            var input = items;
            items = PluginContext.execute(ctx, FILTER, step.name(), () -> {
                var kept = new ArrayList<RecommendItem>();
                for (var item : input) {
                    var decision = strategy.filter(ctx, item, step);
                    if (decision.passed()) kept.add(item);
                    else if (ctx.getRequest().debugMode()) {
                        ctx.getTrace().decision(node.id(), item, "FILTERED", 0, step.name() + ": " + decision.reason());
                    }
                }
                return kept;
            });
            if (items.isEmpty()) break;
        }
        ctx.setCandidates(items);
    }

    private void rank(RecContext ctx, PipelineNode node) {
        var step = node.steps().getFirst();
        String model = step.name();
        var client = registry.model(model);
        if (client != null) {
            PluginContext.run(ctx, RANK, model, () -> predict(ctx, client));
            return;
        }
        var strategy = registry.get(RANK, model, IRankStrategy.class);
        PluginContext.run(ctx, RANK, model, () -> strategy.rank(ctx, step));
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

    private void loadFeatures(RecContext ctx, PipelineNode node) {
        for (var step : node.steps()) {
            var loader = registry.get(FEATURE, step.name(), IFeatureStrategy.class);
            PluginContext.run(ctx, FEATURE, step.name(), () -> {
                var key = new RecContext.FeatureKey(step.name(), step.params());
                var values = ctx.getFeatureCache().computeIfAbsent(key,
                        k -> Map.copyOf(loader.load(ctx.getRequest(), k.params())));
                ctx.getLoadedFeatures().putAll(values);
                ctx.getRequestFeatures().putAll(values);
            });
        }
    }

    private void fuse(RecContext ctx, PipelineNode node) {
        var step = node.steps().getFirst();
        var fusion = registry.get(FUSION, step.name(), IFusionStrategy.class);
        ctx.setCandidates(PluginContext.execute(ctx, FUSION, step.name(), () -> {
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

    private void parallel(PipelineNode group, RecContext ctx, List<IPipelineInterceptor> hooks) {
        var branches = group.children().stream().map(_ -> ctx.fork()).toList();
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.awaitAllSuccessfulOrThrow())) {
            for (int i = 0; i < branches.size(); i++) {
                var child = group.children().get(i);
                var branch = branches.get(i);
                scope.fork(() -> runNode(branch, child, hooks));
            }
            scope.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Parallel group interrupted", e);
        } finally {
            branches.forEach(b -> ctx.getTrace().merge(b.getTrace()));
        }

        // Commit successful branches in declaration order only after all have joined.
        var candidates = new ArrayList<RecommendItem>();
        boolean recalled = false;
        for (int i = 0; i < branches.size(); i++) {
            var child = group.children().get(i);
            var branch = branches.get(i);
            var status = branch.getTrace().current(child.stage()).getStatus();
            if (status == SKIPPED) continue;
            if (status == PARTIAL) ctx.getTrace().current(PARALLEL).setStatus(PARTIAL);
            switch (child.stage()) {
                case PROFILE -> {
                    ctx.setUserProfile(branch.getUserProfile());
                    ctx.setExposureHistory(branch.getExposureHistory());
                }
                case FEATURE -> ctx.getRequestFeatures().putAll(branch.getLoadedFeatures());
                case RECALL -> {
                    if (!recalled) ctx.getHits().clear();
                    recalled = true;
                    candidates.addAll(branch.getCandidates());
                    ctx.getHits().putAll(branch.getHits());
                }
                default -> throw new IllegalStateException("Unsupported parallel stage");
            }
        }
        if (recalled) ctx.setCandidates(candidates);
    }

    public static final class StageFailure extends RuntimeException {
        public final PipelineStage stage;
        public final ExecutionStatus status;

        StageFailure(PipelineNode node, ExecutionStatus status, Exception cause) {
            super(node.id() + " (" + node.stage() + ") " + status, cause);
            this.stage = node.stage();
            this.status = status;
        }
    }
}
