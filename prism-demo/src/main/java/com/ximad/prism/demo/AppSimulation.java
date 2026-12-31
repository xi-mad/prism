package com.ximad.prism.demo;

import com.ximad.prism.Prism;
import com.ximad.prism.core.model.RecRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "prism.simulate", havingValue = "true")
public class AppSimulation implements CommandLineRunner {
    private static final Logger log = LoggerFactory.getLogger(AppSimulation.class);

    private final Prism prism;

    public AppSimulation(Prism prism) {
        this.prism = prism;
    }

    @Override
    public void run(String... args) throws Exception {
        var yaml = new ClassPathResource("static/home.yaml").getContentAsString(StandardCharsets.UTF_8);
        for (String user : List.of("alice", "bob", "charlie", "david")) {
            var result = prism.recommendWithTrace(new RecRequest(user, "1", "home", Map.of(), 25, true), yaml);
            log.info("Simulation {}: {} items, {} {}", user, result.items().size(), result.status(), result.error());
        }
    }
}
