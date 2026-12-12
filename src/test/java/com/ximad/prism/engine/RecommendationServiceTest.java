package com.ximad.prism.engine;

import com.ximad.prism.core.model.RecRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class RecommendationServiceTest {
    @Autowired RecommendationService service;
    private final RecRequest request = new RecRequest("alice", "1", "home", Map.of(), 25, true);

    @ParameterizedTest
    @ValueSource(strings = {
            "pipeline: [{id: hot, type: recall, strategy: HotRecall, params: {count: 2}}]",
            "{\"pipeline\":[{\"id\":\"hot\",\"type\":\"recall\",\"strategy\":\"HotRecall\",\"params\":{\"count\":2}}]}"
    })
    void parsesBothFormats(String source) {
        var result = service.recommendWithTrace(request, source);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(2, result.items().size());
    }

    @Test void demoExecutesBothRankNodes() throws Exception {
        var source = new ClassPathResource("static/home.yaml").getContentAsString(StandardCharsets.UTF_8);
        var result = service.recommendWithTrace(request, source);
        assertEquals(ExecutionStatus.SUCCESS, result.status(), result.error());
        assertEquals(25, result.items().size());
        assertEquals(40, result.trace().getNodes().get("coarse").getOutputCount());
        assertEquals(25, result.trace().getNodes().get("fine").getOutputCount());
    }
}
