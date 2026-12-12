package com.ximad.prism;

import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.engine.RecommendationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "prism.simulate", havingValue = "true")
@Slf4j
@RequiredArgsConstructor
public class AppSimulation implements CommandLineRunner {
    private final RecommendationService service;

    @Override
    public void run(String... args) throws Exception {
        var yaml = new ClassPathResource("static/home.yaml").getContentAsString(StandardCharsets.UTF_8);
        for (String user : List.of("alice", "bob", "charlie", "david")) {
            var result = service.recommendWithTrace(new RecRequest(user, "1", "home", Map.of(), 25, true), yaml);
            log.info("Simulation {}: {} items, {} {}", user, result.items().size(), result.status(), result.error());
        }
    }
}
