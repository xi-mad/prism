package com.ximad.prism.config.model;

import java.util.List;
import java.util.Map;

/** A leaf uses strategy or steps. A parallel group uses nodes. */
public record NodeConfig(String id, String type, String strategy, Map<String, Object> params,
                         List<StepConfig> steps, WhenCondition when, Integer timeoutMs,
                         Integer limit, List<NodeConfig> nodes) {}
