package com.ximad.prism.engine;

import com.ximad.prism.config.model.StepConfig;
import com.ximad.prism.config.model.WhenCondition;
import java.util.List;

public record PipelineNode(String id, PipelineStage stage, WhenCondition when, Integer timeoutMs,
                           Integer limit, List<StepConfig> steps, List<PipelineNode> children) {
    public PipelineNode {
        steps = List.copyOf(steps);
        children = List.copyOf(children);
    }
}
