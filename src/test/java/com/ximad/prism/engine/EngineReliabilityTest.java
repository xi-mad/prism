package com.ximad.prism.engine;

import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.plugin.*;
import com.ximad.prism.controller.RecommendController;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class EngineReliabilityTest {
    private static final AtomicInteger loads = new AtomicInteger();
    private static final CyclicBarrier barrier = new CyclicBarrier(2);

    @TestConfiguration
    static class Plugins {
        @Bean IFeatureStrategy counted() {
            return (request, params) -> Map.of("value", loads.incrementAndGet());
        }
        @Bean InferenceClient echo() {
            return rows -> rows.stream().map(r -> ((Number) r.features().get("value")).doubleValue()).toList();
        }
        @Bean InferenceClient badBatch() { return rows -> List.of(); }
        @Bean IFilterStrategy deny() { return (ctx, item, step) -> new FilterResult(false, "blocked"); }
        @Bean IRecallStrategy blockedRecall() {
            return (ctx, step) -> {
                try { Thread.sleep(5000); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return List.of();
            };
        }
        @Bean IRecallStrategy concurrent() {
            return (ctx, step) -> {
                try {
                    barrier.await(2, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return List.of(new RecommendItem((String) step.params().get("id"), "test"));
            };
        }
        @Bean IRecallStrategy one() {
            return (ctx, step) -> List.of(new RecommendItem("A", "test"));
        }
        @Bean IFilterStrategy broken() {
            return (ctx, item, step) -> { throw new IllegalStateException("filter failed"); };
        }
        @Bean IRecallStrategy unavailable() {
            return (ctx, step) -> { throw new IllegalStateException("offline"); };
        }
        @Bean IFilterStrategy slowFilter() {
            return (ctx, item, step) -> {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new FilterResult(true, null);
            };
        }
        @Bean IHydrationStrategy slow() {
            return (ctx, items, step) -> {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return items;
            };
        }
    }

    @Autowired RecommendationService service;
    @Autowired RecommendController controller;
    @Autowired ScenarioCatalog catalog;
    private static final String ONE = "- {id: source, type: recall, strategy: one}\n";

    private RecommendationService.RecommendResult run(String nodes) {
        return config("pipeline:\n" + nodes);
    }

    private RecommendationService.RecommendResult config(String source) {
        return service.recommendWithTrace(new RecRequest("u", "1", "test", Map.of(), 10, true), source);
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

    @Test void filterTimeoutStopsPipelineEvenWhenPluginReturnsAfterCancellation() {
        var result = run(ONE + "- {id: guard, type: filter, strategy: slowFilter, timeoutMs: 20}");
        assertEquals(ExecutionStatus.TIMEOUT, result.status());
        assertEquals(PipelineStage.FILTER, result.failedStage());
        assertTrue(result.items().isEmpty());
    }

    @Test void exposureRecordedOnceOnSuccess() {
        var result = config("interceptors: [Exposure]\npipeline:\n" + ONE
                + "- {id: end, type: hydration, strategy: MockHydration}");
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertEquals(1, result.trace().getGlobalLogs().stream().filter(l -> l.contains("recorded")).count());
    }

    @Test void conditionalNodesSkipNonMatchingBranches() {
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

    @Test void emptyIsSuccessAndExplainsRemoval() {
        var result = run(ONE + "- {id: guard, type: filter, strategy: deny}");
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertTrue(result.items().isEmpty());
        assertEquals("deny: blocked", result.trace().getExplain().get("A").getLast().detail());
    }

    @Test void successfulChannelsSurviveFailure() {
        var result = run("- {id: r, type: recall, steps: [{name: unavailable}, {name: one}]}");
        assertEquals(ExecutionStatus.PARTIAL, result.status());
        assertEquals("A", result.items().getFirst().getId());
        var recall = result.trace().getNodes().get("r");
        assertEquals(ExecutionStatus.PARTIAL, recall.getStatus());
        assertEquals(ExecutionStatus.FAILED, recall.getPlugins().get("unavailable").getStatus());
    }

    @Test void allChannelsFailedIsNotEmptySuccess() {
        var result = run("- {id: r, type: recall, strategy: unavailable}");
        assertEquals(ExecutionStatus.FAILED, result.status());
        assertEquals(PipelineStage.RECALL, result.failedStage());
        assertTrue(result.items().isEmpty());
    }

    @Test void hydrationTimeoutDoesNotRecordExposureOrLeakSnapshots() {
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

    @Test void snapshotsReflectPostDedupCandidates() {
        var result = config("""
                interceptors: [Performance, Deduplication]
                pipeline:
                  - {id: r, type: recall, steps: [{name: one}, {name: one}]}
                  - {id: sort, type: rank, strategy: MMoERank}
                """);
        assertEquals(ExecutionStatus.SUCCESS, result.status());
        assertEquals(List.of("A"), result.trace().getNodes().get("r").getOutputIds());
    }

    @Test void parallelChildrenRunConcurrentlyAndMergeInDeclarationOrder() {
        var result = run("""
                - id: fanout
                  type: parallel
                  nodes:
                    - {id: first, type: recall, strategy: concurrent, params: {id: b}}
                    - {id: second, type: recall, strategy: concurrent, params: {id: a}}
                """);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(List.of("b","a"), result.items().stream().map(RecommendItem::getId).toList());
        assertEquals(3, result.trace().getNodes().size());
    }

    @Test void repeatedFeaturesUseOneLoadPerRequestAndFeedInference() {
        loads.set(0);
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

    @Test void invalidModelOutputAborts() {
        var result = run(ONE + "- {id: sort, type: rank, strategy: badBatch}");
        assertEquals(ExecutionStatus.FAILED, result.status());
        assertTrue(result.items().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RRF", "WeightedScore", "MaxScore"})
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

    @Test void httpContract() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"userId":"u","config":"pipeline: [{id: r, type: recall, strategy: one}]"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.trace").doesNotExist());
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"userId":"u","config":"{}"}
                """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value("INVALID_CONFIG"));
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"userId":"u","debug":true,"config":"pipeline: [{id: r, type: recall, strategy: unavailable}]"}
                """)).andExpect(status().isInternalServerError()).andExpect(jsonPath("$.failedStage").value("RECALL"))
                .andExpect(jsonPath("$.trace.nodes.r.status").value("FAILED"));
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"userId":"u","config":"pipeline: [{id: r, type: recall, strategy: one}, {id: h, type: hydration, strategy: slow, timeoutMs: 20}]"}
                """)).andExpect(status().isGatewayTimeout()).andExpect(jsonPath("$.status").value("TIMEOUT"));
    }

    @Test void publishingPinningAndRollback() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        for (int i = 1; i <= 2; i++) {
            mvc.perform(post("/api/scenarios/products/versions").contentType("application/json").content("""
                    {"config":"scenarioId: products\\npipeline: [{id: r, type: recall, strategy: HotRecall, params: {count: %d}}]"}
                    """.formatted(i))).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(i));
        }
        mvc.perform(post("/api/scenarios/products/versions").contentType("application/json").content("""
                {"config":"scenarioId: products"}
                """)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"scenario":"products","version":1}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(put("/api/scenarios/products/active/1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.latest").value(2));
        mvc.perform(post("/api/recommend").contentType("application/json").content("""
                {"scenario":"products"}
                """)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
    }

    @Test void publishedPlansReuseCodeAndIsolateRequestData() throws Exception {
        catalog.publish("isolation", "scenarioId: isolation\npipeline:\n" + ONE);
        var published = catalog.resolve("isolation", null);
        assertSame(published.plan(), catalog.resolve("isolation", 1).plan());
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = java.util.stream.IntStream.range(0, 16).mapToObj(i -> pool.submit(() ->
                    service.recommendPublished(new RecRequest("user" + i, "1", "isolation", Map.of(), 1, true),
                            published))).toList();
            var traces = new java.util.HashSet<>();
            for (var future : futures) {
                var result = future.get(5, TimeUnit.SECONDS);
                assertEquals(ExecutionStatus.SUCCESS, result.status());
                assertTrue(traces.add(result.trace()));
                assertEquals(1, result.trace().getExplain().get("A").size());
            }
        }
    }

    @Test void exposesSchemasAndBoundedMetrics() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        run(ONE);
        mvc.perform(get("/api/plugins")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'HotRecall')].parameters.count.defaultValue").value(
                        org.hamcrest.Matchers.contains(50)));
        mvc.perform(get("/api/metrics")).andExpect(status().isOk())
                .andExpect(jsonPath("$['REQUEST.SUCCESS'].calls").exists())
                .andExpect(jsonPath("$['RECALL.SUCCESS'].totalMs").exists());
    }

    @Test void childTimeoutIsAttributedToTheChild() {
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
