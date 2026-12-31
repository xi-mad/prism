package com.ximad.prism.engine;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.ximad.prism.config.ScenarioConfig;

import java.util.*;

public class ScenarioCatalog {
    private static final ObjectMapper JSON_MAPPER = strict(new ObjectMapper());
    private static final ObjectMapper YAML_MAPPER = strict(new ObjectMapper(new YAMLFactory()));

    private final PipelineCompiler compiler;
    private final Map<String, History> histories = new HashMap<>();

    private static final class History {
        final List<Published> sources = new ArrayList<>();
        int active;
    }

    public record Prepared(String scenarioId, ExecutionPlan plan) {}
    public record Published(Revision revision, ExecutionPlan plan) {}
    public record Versions(int active, int latest) {}
    public record Revision(int version, String config) {}

    public ScenarioCatalog(PipelineCompiler compiler) {
        this.compiler = compiler;
    }

    private static ObjectMapper strict(ObjectMapper mapper) {
        return mapper
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    }

    public Prepared prepare(String source) {
        if (source == null || source.isBlank()) {
            throw new PipelineCompiler.InvalidConfig("Missing configuration");
        }
        ScenarioConfig config;
        try {
            var mapper = source.trim().startsWith("{") ? JSON_MAPPER : YAML_MAPPER;
            config = mapper.readValue(source, ScenarioConfig.class);
        } catch (JsonProcessingException e) {
            var loc = e.getLocation();
            throw new PipelineCompiler.InvalidConfig((loc == null ? "" : "Line " + loc.getLineNr() + ": ")
                    + e.getOriginalMessage().split("\n", 2)[0]);
        } catch (Exception e) {
            throw new PipelineCompiler.InvalidConfig("Invalid configuration");
        }
        return new Prepared(config.scenarioId(), compiler.compile(config));
    }

    public Versions publish(String scenario, String source) {
        var prepared = prepare(source);
        PipelineCompiler.require(scenario.equals(prepared.scenarioId()), "scenarioId must match path");
        synchronized (histories) {
            var history = histories.computeIfAbsent(scenario, _ -> new History());
            var revision = new Revision(history.sources.size() + 1, source);
            history.sources.add(new Published(revision, prepared.plan()));
            history.active = history.sources.size();
            return new Versions(history.active, history.active);
        }
    }

    public Versions versions(String scenario) {
        synchronized (histories) {
            var h = history(scenario);
            return new Versions(h.active, h.sources.size());
        }
    }

    public Published resolve(String scenario, Integer requested) {
        synchronized (histories) {
            var h = history(scenario);
            int v = requested == null ? h.active : requested;
            if (v < 1 || v > h.sources.size()) throw new NoSuchElementException("Unknown version");
            return h.sources.get(v - 1);
        }
    }

    public Versions activate(String scenario, int version) {
        synchronized (histories) {
            var h = history(scenario);
            h.active = resolve(scenario, version).revision().version();
            return new Versions(h.active, h.sources.size());
        }
    }

    private History history(String scenario) {
        var h = histories.get(scenario);
        if (h == null) throw new NoSuchElementException("Unknown scenario");
        return h;
    }
}
