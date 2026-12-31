package com.ximad.prism.demo;

import com.ximad.prism.Prism;
import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.plugin.IHydrationStrategy;
import com.ximad.prism.plugin.IRecallStrategy;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class DemoWebIntegrationTest {

    @TestConfiguration
    static class TestPlugins {
        @Bean IRecallStrategy one() { return (ctx, step) -> List.of(new RecommendItem("A", "test")); }
        @Bean IRecallStrategy unavailable() { return (ctx, step) -> { throw new IllegalStateException("offline"); }; }
        @Bean IHydrationStrategy slow() {
            return (ctx, items, step) -> {
                try { Thread.sleep(5000); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return items;
            };
        }
    }

    @Autowired Prism prism;
    @Autowired RecommendController controller;

    @ParameterizedTest
    @ValueSource(strings = {
            "pipeline: [{id: hot, type: recall, strategy: HotRecall, params: {count: 2}}]",
            "{\"pipeline\":[{\"id\":\"hot\",\"type\":\"recall\",\"strategy\":\"HotRecall\",\"params\":{\"count\":2}}]}"
    })
    void parsesBothFormats(String source) {
        var result = prism.recommendWithTrace(new RecRequest("alice", "1", "home", Map.of(), 25, true), source);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(2, result.items().size());
    }

    @Test
    void demoExecutesHomePipelineEndToEnd() throws Exception {
        var source = new ClassPathResource("static/home.yaml").getContentAsString(StandardCharsets.UTF_8);
        var result = prism.recommendWithTrace(new RecRequest("alice", "1", "home", Map.of(), 25, true), source);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(25, result.items().size());
        assertEquals(40, result.trace().getNodes().get("coarse").getOutputCount());
        assertEquals(25, result.trace().getNodes().get("fine").getOutputCount());
    }

    @Test
    void httpContract() throws Exception {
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

    @Test
    void publishingPinningAndRollback() throws Exception {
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
        mvc.perform(get("/api/scenarios/products/versions")).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(1)).andExpect(jsonPath("$.latest").value(2));
        mvc.perform(get("/api/scenarios/products/versions/1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void exposesStrategiesSchemasAndMetrics() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        prism.recommendWithTrace(new RecRequest("u", "1", "test", Map.of(), 10, true),
                "pipeline: [{id: r, type: recall, strategy: one}]");
        mvc.perform(get("/api/strategies")).andExpect(status().isOk())
                .andExpect(jsonPath("$.recall").isArray())
                .andExpect(jsonPath("$.fusion", Matchers.hasItems("MaxScore", "RRF", "WeightedScore")));
        mvc.perform(get("/api/plugins")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == 'HotRecall')].parameters.count.defaultValue")
                        .value(Matchers.contains(50)))
                .andExpect(jsonPath("$[?(@.name == 'RRF')].parameters.k.defaultValue")
                        .value(Matchers.contains(60)));
        mvc.perform(get("/api/metrics")).andExpect(status().isOk())
                .andExpect(jsonPath("$['REQUEST.SUCCESS'].calls").exists())
                .andExpect(jsonPath("$['RECALL.SUCCESS'].totalMs").exists());
    }
}
