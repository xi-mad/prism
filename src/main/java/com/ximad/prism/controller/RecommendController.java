package com.ximad.prism.controller;

import com.ximad.prism.core.model.RecRequest;
import com.ximad.prism.engine.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Slf4j
public class RecommendController {

    private final RecommendationService recommendationService;
    
    private final PluginRegistry plugins;
    private final ScenarioCatalog catalog;
    private final PipelineMetrics metrics;

    /**
     * 使用自定义配置获取推荐
     */
    @PostMapping("/recommend")
    public ResponseEntity<Map<String, Object>> recommendWithConfig(@RequestBody RecommendRequest req) {
        log.info("API POST Request: userId={}", req.userId());
        
        boolean debug = Boolean.TRUE.equals(req.debug());
        String config = req.config();
        Integer version = req.version();
        var request = new RecRequest(req.userId(), "1", req.scenario(), new HashMap<>(), 0, debug);
        RecommendationService.RecommendResult result;
        if (config == null && req.scenario() != null) {
            var published = catalog.resolve(req.scenario(), version);
            version = published.revision().version();
            result = recommendationService.recommendPublished(request, published);
        } else {
            if (version != null) throw new IllegalArgumentException("version requires scenario without inline config");
            result = recommendationService.recommendWithTrace(request, config);
        }

        Map<String, Object> response = new HashMap<>();
        if (version != null) response.put("version", version);
        response.put("userId", req.userId());
        response.put("scenario", req.scenario());
        response.put("total", result.items().size());
        response.put("items", result.items());
        
        if (debug) {
            response.put("trace", result.trace());
        }
        
        response.put("status", result.status());
        if (result.failedStage() != null) response.put("failedStage", result.failedStage());
        if (result.error() != null) response.put("error", result.error());
        int code = switch (result.status()) {
            case SUCCESS, PARTIAL, SKIPPED -> 200;
            case INVALID_CONFIG -> 400;
            case FAILED -> 500;
            case TIMEOUT -> 504;
        };
        return ResponseEntity.status(code).body(response);
    }

    /**
     * 获取所有可用策略 (Debug 模式)
     */
    @GetMapping("/strategies")
    public Map<String, Object> getStrategies() {
        return plugins.names();
    }

    @GetMapping("/plugins")
    public List<PluginRegistry.Descriptor> descriptors() { return plugins.descriptors(); }

    @GetMapping("/metrics")
    public Map<String, PipelineMetrics.Sample> metrics() { return metrics.snapshot(); }

    public record Publication(String config) {}

    @PostMapping("/scenarios/{name}/versions")
    public ScenarioCatalog.Versions publish(@PathVariable String name, @RequestBody Publication body) {
        return catalog.publish(name, body.config());
    }

    @GetMapping("/scenarios/{name}/versions")
    public ScenarioCatalog.Versions versions(@PathVariable String name) { return catalog.versions(name); }

    @GetMapping("/scenarios/{name}/versions/{version}")
    public ScenarioCatalog.Revision revision(@PathVariable String name, @PathVariable int version) {
        return catalog.resolve(name, version).revision();
    }

    @PutMapping("/scenarios/{name}/active/{version}")
    public ScenarioCatalog.Versions activate(@PathVariable String name, @PathVariable int version) {
        return catalog.activate(name, version);
    }

    @ExceptionHandler({IllegalArgumentException.class, NoSuchElementException.class})
    public ResponseEntity<Map<String, String>> invalid(RuntimeException e) {
        return ResponseEntity.status(e instanceof NoSuchElementException ? 404 : 400)
                .body(Map.of("error", e.getMessage()));
    }

    public record RecommendRequest(String userId, String scenario, Boolean debug, String config, Integer version) {}
}
