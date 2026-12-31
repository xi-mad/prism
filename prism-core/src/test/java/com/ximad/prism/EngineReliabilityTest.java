package com.ximad.prism;

import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.PluginRegistry.Parameter;
import com.ximad.prism.engine.PluginRegistry.Parameterized;
import com.ximad.prism.plugin.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class EngineReliabilityTest {
    private static final String ONE = "- {id: source, type: recall, strategy: one}\n";

    private AtomicInteger loads;
    private CyclicBarrier barrier;
    private Prism prism;

    @BeforeEach
    void setUp() {
        loads = new AtomicInteger();
        barrier = new CyclicBarrier(2);

        final class HotRecallStub implements IRecallStrategy, Parameterized {
            @Override
            public Map<String, Parameter> schema() {
                return Map.of("count", Parameter.integer(50, 0));
            }

            @Override
            public List<RecommendItem> recall(RecContext ctx, StepConfig step) {
                int count = (int) step.params().getOrDefault("count", 50);
                var items = new ArrayList<RecommendItem>();
                for (int i = 0; i < count; i++) {
                    var item = new RecommendItem("hot-item-" + i, "JOB");
                    item.setScore(0.9 - (i * 0.001));
                    items.add(item);
                }
                return items;
            }
        }

        prism = Prism.builder()
                .withBuiltins()
                .feature("counted", (request, params) -> Map.of("value", loads.incrementAndGet()))
                .model("echo", rows -> rows.stream()
                        .map(r -> ((Number) r.features().get("value")).doubleValue()).toList())
                .model("badBatch", rows -> List.of())
                .filter("deny", (ctx, item, step) -> new FilterResult(false, "blocked"))
                .filter("broken", (ctx, item, step) -> { throw new IllegalStateException("filter failed"); })
                .filter("slowFilter", (ctx, item, step) -> {
                    try { Thread.sleep(5000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return new FilterResult(true, null);
                })
                .recall("HotRecall", new HotRecallStub())
                .recall("one", (ctx, step) -> List.of(new RecommendItem("A", "test")))
                .recall("unavailable", (ctx, step) -> { throw new IllegalStateException("offline"); })
                .recall("blockedRecall", (ctx, step) -> {
                    try { Thread.sleep(5000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return List.of();
                })
                .recall("concurrent", (ctx, step) -> {
                    try { barrier.await(2, TimeUnit.SECONDS); }
                    catch (Exception e) { throw new IllegalStateException(e); }
                    return List.of(new RecommendItem((String) step.params().get("id"), "test"));
                })
                .rank("SimpleRank", (ctx, step) -> {})
                .hydration("MockHydration", (ctx, items, step) -> items)
                .hydration("slow", (ctx, items, step) -> {
                    try { Thread.sleep(5000); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return items;
                })
                .fusion("CombMNZ", (hits, params) ->
                        hits.stream().mapToDouble(h -> h.weight() * h.item().getScore()).sum() * hits.size())
                .interceptor("Exposure", new IPipelineInterceptor() {
                    @Override public int order() { return 10; }
                    @Override public void onSuccess(RecContext ctx) {
                        if (!ctx.getCandidates().isEmpty()) {
                            ctx.getTrace().log("Successfully recorded {} items", ctx.getCandidates().size());
                        }
                    }
                })
                .build();
    }

    private Prism.RecommendResult run(String nodes) {
        return config("pipeline:\n" + nodes);
    }

    private Prism.RecommendResult config(String source) {
        return prism.recommendWithTrace(new RecRequest("u", "1", "test", Map.of(), 10, true), source);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "pipeline: [{id: hot, type: recall, strategy: HotRecall, params: {count: 2}}]",
            "{\"pipeline\":[{\"id\":\"hot\",\"type\":\"recall\",\"strategy\":\"HotRecall\",\"params\":{\"count\":2}}]}"
    })
    void parsesBothYamlAndJson(String source) {
        var result = config(source);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(2, result.items().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ", timeoutMs: 1000"})
    void filterFailureNeverReturnsUnfilteredItems(String timeout) {
        var result = run(ONE + "- {id: guard, type: filter, strategy: broken" + timeout + "}\n"
                + "- {id: next, type: rank, strategy: SimpleRank}");
        assertTrue(result.items().isEmpty());
        assertEquals(ExecutionStatus.FAILED, result.status());
        assertEquals(PipelineStage.FILTER, result.failedStage());
        var guard = result.trace().getNodes().get("guard");
        assertEquals(ExecutionStatus.FAILED, guard.getPlugins().get("broken").getStatus());
        assertEquals(ExecutionStatus.FAILED, guard.getStatus());
        assertFalse(result.trace().getNodes().containsKey("next"));
    }

    @Test
    void filterTimeoutStopsPipelineEvenWhenPluginReturnsAfterCancellation() {
        var result = run(ONE + "- {id: guard, type: filter, strategy: slowFilter, timeoutMs: 20}");
        assertEquals(ExecutionStatus.TIMEOUT, result.status());
        assertEquals(PipelineStage.FILTER, result.failedStage());
        assertTrue(result.items().isEmpty());
    }

    @Test
    void exposureRecordedOnceOnSuccess() {
        var result = config("interceptors: [Exposure]\npipeline:\n" + ONE
                + "- {id: end, type: hydration, strategy: MockHydration}");
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertEquals(1, result.trace().getGlobalLogs().stream().filter(l -> l.contains("recorded")).count());
    }

    @Test
    void conditionalNodesSkipNonMatchingBranches() {
        var result = config("""
                experiments: [{id: exp, groups: [{name: active, range: "0-999"}]}]
                pipeline:
                  - {id: test, type: experiment, strategy: ExperimentStrategy}
                  - {id: yes, type: recall, strategy: one, when: {experiment: exp, variant: active}}
                  - {id: no, type: recall, strategy: unavailable, when: {experiment: exp, variant: default}}
                """);
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertEquals("A", result.items().getFirst().getId());
        assertEquals(ExecutionStatus.SKIPPED, result.trace().getNodes().get("no").getStatus());
    }

    @Test
    void emptyIsSuccessAndExplainsRemoval() {
        var result = run(ONE + "- {id: guard, type: filter, strategy: deny}");
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertTrue(result.items().isEmpty());
        assertEquals("deny: blocked", result.trace().getExplain().get("A").getLast().detail());
    }

    @Test
    void successfulChannelsSurviveFailure() {
        var result = run("- {id: r, type: recall, steps: [{name: unavailable}, {name: one}]}");
        assertEquals(ExecutionStatus.PARTIAL, result.status());
        assertEquals("A", result.items().getFirst().getId());
        var recall = result.trace().getNodes().get("r");
        assertEquals(ExecutionStatus.PARTIAL, recall.getStatus());
        assertEquals(ExecutionStatus.FAILED, recall.getPlugins().get("unavailable").getStatus());
    }

    @Test
    void allChannelsFailedIsNotEmptySuccess() {
        var result = run("- {id: r, type: recall, strategy: unavailable}");
        assertEquals(ExecutionStatus.FAILED, result.status());
        assertEquals(PipelineStage.RECALL, result.failedStage());
        assertTrue(result.items().isEmpty());
    }

    @Test
    void hydrationTimeoutDoesNotRecordExposureOrLeakSnapshots() {
        var result = config("interceptors: [Performance, Exposure]\npipeline:\n" + ONE
                + "- {id: end, type: hydration, timeoutMs: 20, strategy: slow}");
        assertEquals(ExecutionStatus.TIMEOUT, result.status());
        assertTrue(result.items().isEmpty());
        var hydration = result.trace().getNodes().get("end");
        assertEquals(ExecutionStatus.TIMEOUT, hydration.getStatus());
        assertEquals(List.of("A"), hydration.getInputIds());
        assertTrue(hydration.getOutputIds().isEmpty());
        assertTrue(result.trace().getGlobalLogs().stream().noneMatch(log -> log.contains("recorded")));
        var next = config("interceptors: [Performance]\npipeline: [{id: end, type: hydration, strategy: MockHydration}]");
        assertEquals(ExecutionStatus.SUCCESS, next.status());
        assertTrue(next.trace().getNodes().get("end").getInputIds().isEmpty());
    }

    @Test
    void snapshotsReflectPostDedupCandidates() {
        var result = config("""
                interceptors: [Performance, Deduplication]
                pipeline:
                  - {id: r, type: recall, steps: [{name: one}, {name: one}]}
                  - {id: sort, type: rank, strategy: SimpleRank}
                """);
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertEquals(List.of("A"), result.trace().getNodes().get("r").getOutputIds());
    }

    @Test
    void parallelChildrenRunConcurrentlyAndMergeInDeclarationOrder() {
        var result = run("""
                - id: fanout
                  type: parallel
                  nodes:
                    - {id: first, type: recall, strategy: concurrent, params: {id: b}}
                    - {id: second, type: recall, strategy: concurrent, params: {id: a}}
                """);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(List.of("b", "a"), result.items().stream().map(RecommendItem::getId).toList());
        assertEquals(3, result.trace().getNodes().size());
    }

    @Test
    void repeatedFeaturesUseOneLoadPerRequestAndFeedInference() {
        for (int i = 1; i <= 2; i++) {
            var result = run(ONE + """
                    - {id: load, type: feature, strategy: counted}
                    - {id: reuse, type: feature, strategy: counted}
                    - {id: score, type: rank, strategy: echo}
                    """);
            assertEquals(ExecutionStatus.SUCCESS, result.status());
            assertEquals((double) i, result.items().getFirst().getScore());
            assertEquals(i, loads.get());
        }
    }

    @Test
    void invalidModelOutputAborts() {
        var result = run(ONE + "- {id: sort, type: rank, strategy: badBatch}");
        assertEquals(ExecutionStatus.FAILED, result.status());
        assertTrue(result.items().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RRF", "WeightedScore", "MaxScore", "CombMNZ"})
    void fusionDeduplicatesAndScores(String strategy) {
        var result = run("""
                - id: r
                  type: recall
                  steps:
                    - {name: HotRecall, weight: 2, params: {count: 1}}
                    - {name: HotRecall, params: {count: 1}}
                - {id: merge, type: fusion, strategy: %s}
                """.formatted(strategy));
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(1, result.items().size());
        double expected = switch (strategy) {
            case "RRF" -> 3.0 / 61;
            case "WeightedScore" -> 2.7;
            case "CombMNZ" -> 5.4;
            default -> 0.9;
        };
        assertEquals(expected, result.items().getFirst().getScore(), 1e-10);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "timeouts: {BAD: 5}", "timeouts: {FILTER: 0}", "timeouts: {default: 1.5}",
            "interceptors: [Unknown]", "recall: []", "pipeline: []", "pipeline: [null]",
            "pipeline: [{id: r, type: recall, strategy: HotRecall, params: {count: -1}}]",
            "pipeline: [{id: r, type: filter, strategy: one}]",
            "pipeline: [{id: r, type: rank, strategy: Missing}]",
            "pipeline: [{id: r, type: recall, strategy: one}, {id: r, type: recall, strategy: one}]",
            "pipeline: [{id: x, type: parallel, nodes: [{id: r, type: rank, strategy: SimpleRank}]}]",
            "pipeline: [{id: r, type: recall, strategy: one, when: {experiment: missing, variant: bad}}]",
            "experiments: [{id: exp, groups: [{name: x, range: 0-100}, {name: y, range: 100-999}]}]",
            "pipeline: []\npipeline: []", "pipeline: ["
    })
    void rejectsInvalidConfigBeforeExecution(String yaml) {
        var result = config(yaml);
        assertEquals(ExecutionStatus.INVALID_CONFIG, result.status());
        assertNotNull(result.error());
        assertTrue(result.trace().getNodes().isEmpty());
    }

    @Test
    void publishedPlansReuseCodeAndIsolateRequestData() throws Exception {
        prism.publish("isolation", "scenarioId: isolation\npipeline:\n" + ONE);
        var published = prism.resolve("isolation", null);
        assertSame(published.plan(), prism.resolve("isolation", 1).plan());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.IntStream.range(0, 16).mapToObj(i -> pool.submit(() ->
                    prism.recommendPublished(new RecRequest("user" + i, "1", "isolation", Map.of(), 1, true),
                            published))).toList();
            var traces = new HashSet<>();
            for (var future : futures) {
                var result = future.get(5, TimeUnit.SECONDS);
                assertEquals(ExecutionStatus.SUCCESS, result.status());
                assertTrue(traces.add(result.trace()));
                assertEquals(1, result.trace().getExplain().get("A").size());
            }
        }
    }

    @Test
    void exposesSchemasAndBoundedMetrics() {
        run(ONE);
        var hot = prism.plugins().descriptors().stream()
                .filter(d -> d.name().equals("HotRecall")).findFirst().orElseThrow();
        assertEquals(50, hot.parameters().get("count").defaultValue());
        var snapshot = prism.metrics().snapshot();
        assertTrue(snapshot.containsKey("REQUEST.SUCCESS"));
        assertTrue(snapshot.containsKey("RECALL.SUCCESS"));
    }

    @Test
    void childTimeoutIsAttributedToTheChild() {
        var result = run("""
                - id: parent
                  type: parallel
                  nodes:
                    - {id: blocked, type: recall, strategy: blockedRecall, timeoutMs: 25}
                """);
        assertEquals(ExecutionStatus.TIMEOUT, result.status());
        assertEquals(PipelineStage.RECALL, result.failedStage());
        assertEquals(ExecutionStatus.TIMEOUT, result.trace().getNodes().get("blocked").getStatus());
    }
}
