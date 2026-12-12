package com.ximad.prism.engine;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.context.RecScope;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.plugin.IPipelineInterceptor;
import com.ximad.prism.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.StructuredTaskScope;

import static com.ximad.prism.engine.ExecutionStatus.*;
import static com.ximad.prism.engine.PipelineStage.*;

@Component
@RequiredArgsConstructor
public class PipelineExecutor {
    private final ExperimentService shunting;
    private final ProfileService profiling;
    private final RecallService recalling;
    private final FilterService filtering;
    private final RankService ranking;
    private final RerankService reranking;
    private final HydrationService hydrating;
    private final EnrichmentService enrichment;
    private final PipelineMetrics metrics;

    public List<RecommendItem> execute(ExecutionPlan plan) {
        var ctx = RecScope.CTX.get();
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
            case EXPERIMENT -> shunting.shunt(ctx, node);
            case PROFILE -> profiling.loadProfile(ctx, node);
            case RECALL -> recalling.parallelRecall(ctx, node);
            case FILTER -> filtering.applyFilters(ctx, node);
            case RANK -> ranking.multiObjectiveRank(ctx, node);
            case RERANK -> reranking.applyStrategy(ctx, node);
            case HYDRATION -> ctx.setCandidates(hydrating.fillAndRecord(ctx, node));
            case FEATURE -> enrichment.load(ctx, node);
            case FUSION -> enrichment.fuse(ctx, node);
            case PARALLEL -> parallel(node, ctx, hooks);
        }
    }

    private void parallel(PipelineNode group, RecContext ctx, List<IPipelineInterceptor> hooks) {
        var branches = group.children().stream().map(_ -> ctx.fork()).toList();
        try (var scope = StructuredTaskScope.open(StructuredTaskScope.Joiner.awaitAllSuccessfulOrThrow())) {
            for (int i = 0; i < branches.size(); i++) {
                var child = group.children().get(i);
                var branch = branches.get(i);
                scope.fork(() -> ScopedValue.where(RecScope.CTX, branch).run(() -> runNode(branch, child, hooks)));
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

    static final class StageFailure extends RuntimeException {
        final PipelineStage stage;
        final ExecutionStatus status;

        StageFailure(PipelineNode node, ExecutionStatus status, Exception cause) {
            super(node.id() + " (" + node.stage() + ") " + status, cause);
            this.stage = node.stage();
            this.status = status;
        }
    }
}
