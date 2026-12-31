package com.ximad.prism.engine;

import com.ximad.prism.config.ScenarioConfig.ExperimentDef;
import com.ximad.prism.config.ScenarioConfig.StepConfig;
import com.ximad.prism.config.ScenarioConfig.WhenCondition;
import com.ximad.prism.plugin.IPipelineInterceptor;

import java.util.List;

public record ExecutionPlan(
        List<PipelineNode> nodes,
        List<IPipelineInterceptor> interceptors,
        List<ExperimentDef> experiments
) {
    public ExecutionPlan {
        experiments = experiments == null ? List.of() : List.copyOf(experiments);
        nodes = List.copyOf(nodes);
        interceptors = List.copyOf(interceptors);
    }

    public record PipelineNode(
            String id,
            PipelineStage stage,
            WhenCondition when,
            Integer timeoutMs,
            Integer limit,
            List<StepConfig> steps,
            List<PipelineNode> children
    ) {
        public PipelineNode {
            steps = List.copyOf(steps);
            children = List.copyOf(children);
        }
    }
}
