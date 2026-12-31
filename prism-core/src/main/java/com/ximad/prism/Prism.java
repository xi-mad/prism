package com.ximad.prism;

import com.ximad.prism.builtin.BuiltinFusions;
import com.ximad.prism.builtin.DeduplicationInterceptor;
import com.ximad.prism.builtin.ExperimentStrategy;
import com.ximad.prism.builtin.PerformanceInterceptor;
import com.ximad.prism.core.context.ProcessTrace;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.*;
import com.ximad.prism.plugin.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public final class Prism {
    private static final Logger log = LoggerFactory.getLogger(Prism.class);

    public record RecommendResult(
            List<RecommendItem> items,
            ProcessTrace trace,
            ExecutionStatus status,
            PipelineStage failedStage,
            String error
    ) {}

    private final PluginRegistry plugins;
    private final ScenarioCatalog catalog;
    private final PipelineExecutor executor;
    private final PipelineMetrics metrics;

    private Prism(PluginRegistry plugins, ScenarioCatalog catalog,
                  PipelineExecutor executor, PipelineMetrics metrics) {
        this.plugins = plugins;
        this.catalog = catalog;
        this.executor = executor;
        this.metrics = metrics;
    }

    public static Builder builder() { return new Builder(); }

    public PluginRegistry plugins() { return plugins; }
    public ScenarioCatalog catalog() { return catalog; }
    public PipelineMetrics metrics() { return metrics; }

    public List<RecommendItem> recommend(RecRequest request, String configContent) {
        return recommendWithTrace(request, configContent).items();
    }

    public RecommendResult recommendWithTrace(RecRequest request, String configContent) {
        return execute(request, () -> catalog.prepare(configContent).plan());
    }

    public RecommendResult recommendPublished(RecRequest request, ScenarioCatalog.Published published) {
        return execute(request, published::plan);
    }

    public ScenarioCatalog.Versions publish(String scenario, String config) {
        return catalog.publish(scenario, config);
    }

    public ScenarioCatalog.Versions versions(String scenario) {
        return catalog.versions(scenario);
    }

    public ScenarioCatalog.Published resolve(String scenario, Integer version) {
        return catalog.resolve(scenario, version);
    }

    public ScenarioCatalog.Versions activate(String scenario, int version) {
        return catalog.activate(scenario, version);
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
            var items = executor.execute(ctx, plan);
            var status = trace.hasPartialResults() ? ExecutionStatus.PARTIAL : ExecutionStatus.SUCCESS;
            return new RecommendResult(items, trace, status, null, null);
        } catch (PipelineCompiler.InvalidConfig e) {
            return new RecommendResult(List.of(), trace, ExecutionStatus.INVALID_CONFIG, null, e.getMessage());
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

    public static final class Builder {
        private final Map<String, IExperimentStrategy> experiments = new HashMap<>();
        private final Map<String, IProfileStrategy> profiles = new HashMap<>();
        private final Map<String, IRecallStrategy> recalls = new HashMap<>();
        private final Map<String, IFilterStrategy> filters = new HashMap<>();
        private final Map<String, IRankStrategy> ranks = new HashMap<>();
        private final Map<String, IRerankStrategy> reranks = new HashMap<>();
        private final Map<String, IHydrationStrategy> hydrations = new HashMap<>();
        private final Map<String, IFeatureStrategy> features = new HashMap<>();
        private final Map<String, IFusionStrategy> fusions = new HashMap<>();
        private final Map<String, InferenceClient> models = new HashMap<>();
        private final Map<String, IPipelineInterceptor> interceptors = new HashMap<>();

        public Builder withBuiltins() {
            experiment("ExperimentStrategy", new ExperimentStrategy());
            fusion("MaxScore", BuiltinFusions.maxScore());
            fusion("WeightedScore", BuiltinFusions.weightedScore());
            fusion("RRF", BuiltinFusions.rrf());
            interceptor("Performance", new PerformanceInterceptor());
            interceptor("Deduplication", new DeduplicationInterceptor());
            return this;
        }

        public Builder experiment(String name, IExperimentStrategy s) { experiments.put(name, s); return this; }
        public Builder experiments(Map<String, IExperimentStrategy> map) { experiments.putAll(map); return this; }
        public Builder profile(String name, IProfileStrategy s) { profiles.put(name, s); return this; }
        public Builder profiles(Map<String, IProfileStrategy> map) { profiles.putAll(map); return this; }
        public Builder recall(String name, IRecallStrategy s) { recalls.put(name, s); return this; }
        public Builder recalls(Map<String, IRecallStrategy> map) { recalls.putAll(map); return this; }
        public Builder filter(String name, IFilterStrategy s) { filters.put(name, s); return this; }
        public Builder filters(Map<String, IFilterStrategy> map) { filters.putAll(map); return this; }
        public Builder rank(String name, IRankStrategy s) { ranks.put(name, s); return this; }
        public Builder ranks(Map<String, IRankStrategy> map) { ranks.putAll(map); return this; }
        public Builder model(String name, InferenceClient c) { models.put(name, c); return this; }
        public Builder models(Map<String, InferenceClient> map) { models.putAll(map); return this; }
        public Builder rerank(String name, IRerankStrategy s) { reranks.put(name, s); return this; }
        public Builder reranks(Map<String, IRerankStrategy> map) { reranks.putAll(map); return this; }
        public Builder hydration(String name, IHydrationStrategy s) { hydrations.put(name, s); return this; }
        public Builder hydrations(Map<String, IHydrationStrategy> map) { hydrations.putAll(map); return this; }
        public Builder feature(String name, IFeatureStrategy s) { features.put(name, s); return this; }
        public Builder features(Map<String, IFeatureStrategy> map) { features.putAll(map); return this; }
        public Builder fusion(String name, IFusionStrategy s) { fusions.put(name, s); return this; }
        public Builder fusions(Map<String, IFusionStrategy> map) { fusions.putAll(map); return this; }
        public Builder interceptor(String name, IPipelineInterceptor i) { interceptors.put(name, i); return this; }
        public Builder interceptors(Map<String, IPipelineInterceptor> map) { interceptors.putAll(map); return this; }

        public Prism build() {
            var registry = new PluginRegistry(
                    experiments, profiles, recalls, filters, ranks,
                    reranks, hydrations, features, fusions, models);
            var compiler = new PipelineCompiler(registry, interceptors);
            var catalog = new ScenarioCatalog(compiler);
            var metrics = new PipelineMetrics();
            var executor = new PipelineExecutor(registry, metrics);
            return new Prism(registry, catalog, executor, metrics);
        }
    }
}
