package com.ximad.prism.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.ximad.prism.config.model.ScenarioConfig;
import com.ximad.prism.engine.parser.ConfigParser;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class ScenarioCatalog {
    private final List<ConfigParser> parsers;
    private final PipelineCompiler compiler;
    private final Map<String, History> histories = new HashMap<>();

    private static class History {
        final List<Published> sources = new ArrayList<>();
        int active;
    }

    public record Prepared(String scenarioId, ExecutionPlan plan) {}
    public record Published(Revision revision, ExecutionPlan plan) {}
    public record Versions(int active, int latest) {}
    public record Revision(int version, String config) {}

    public Prepared prepare(String source) {
        if (source == null || source.isBlank()) throw new ScenarioValidator.InvalidConfig("Missing configuration");
        ScenarioConfig config;
        try {
            var parser = parsers.stream().filter(p -> p.supports(source)).findFirst().orElseThrow();
            config = parser.parse(source);
        } catch (JsonProcessingException e) {
            var loc = e.getLocation();
            throw new ScenarioValidator.InvalidConfig((loc == null ? "" : "Line " + loc.getLineNr() + ": ")
                    + e.getOriginalMessage().split("\n", 2)[0]);
        } catch (Exception e) {
            throw new ScenarioValidator.InvalidConfig("Invalid configuration");
        }
        var plan = compiler.compile(config);
        return new Prepared(config.scenarioId(), plan);
    }

    public Versions publish(String scenario, String source) {
        var prepared = prepare(source);
        ScenarioValidator.require(scenario.equals(prepared.scenarioId()), "scenarioId must match path");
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
