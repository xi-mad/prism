package com.ximad.prism.config.model;

import java.util.List;
import java.util.Map;

public record ScenarioConfig(String scenarioId, List<ExperimentDef> experiments,
                             List<String> interceptors, Map<String, Integer> timeouts, List<NodeConfig> pipeline) {}
