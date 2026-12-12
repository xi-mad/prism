package com.ximad.prism.engine;

import com.ximad.prism.core.context.ProcessTrace;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.context.RecScope;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Supplier;

@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendationService {
    private final PipelineExecutor pipelineExecutor;
    private final ScenarioCatalog catalog;
    private final PipelineMetrics metrics;

    public List<RecommendItem> recommend(RecRequest request, String configContent) {
        return recommendWithTrace(request, configContent).items();
    }

    public RecommendResult recommendWithTrace(RecRequest request, String configContent) {
        return execute(request, () -> catalog.prepare(configContent).plan());
    }

    public RecommendResult recommendPublished(RecRequest request, ScenarioCatalog.Published published) {
        return execute(request, published::plan);
    }

    private RecommendResult execute(RecRequest request, Supplier<ExecutionPlan> source) {
        long start = System.nanoTime();
        var result = run(request, source);
        metrics.record("REQUEST", result.status(), start);
        return result;
    }

    private RecommendResult run(RecRequest request, Supplier<ExecutionPlan> source) {
        var ctx = new RecContext(request);
        var trace = ctx.getTrace();
        try {
            var plan = source.get();
            var items = ScopedValue.where(RecScope.CTX, ctx).call(() -> pipelineExecutor.execute(plan));
            var status = trace.hasPartialResults() ? ExecutionStatus.PARTIAL : ExecutionStatus.SUCCESS;
            return new RecommendResult(items, trace, status, null, null);
        } catch (ScenarioValidator.InvalidConfig e) {
            return invalid(trace, e.getMessage());
        } catch (PipelineExecutor.StageFailure e) {
            log.error("Pipeline stage failed: {}", e.stage, e);
            return new RecommendResult(List.of(), trace, e.status, e.stage, e.getMessage());
        } catch (RuntimeException e) {
            log.error("Pipeline execution failed", e);
            return new RecommendResult(List.of(), trace, ExecutionStatus.FAILED, null, "Pipeline execution failed");
        } finally {
            if (request.debugMode()) log.info("{}", trace.printSummary());
        }
    }

    private RecommendResult invalid(ProcessTrace trace, String message) {
        return new RecommendResult(List.of(), trace, ExecutionStatus.INVALID_CONFIG, null, message);
    }

    public record RecommendResult(List<RecommendItem> items, ProcessTrace trace, ExecutionStatus status,
                                  PipelineStage failedStage, String error) {}
}
