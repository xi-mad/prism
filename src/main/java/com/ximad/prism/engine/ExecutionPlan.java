package com.ximad.prism.engine;

import com.ximad.prism.plugin.IPipelineInterceptor;
import com.ximad.prism.config.model.ExperimentDef;
import java.util.List;

public record ExecutionPlan(List<PipelineNode> nodes, List<IPipelineInterceptor> interceptors,
                            List<ExperimentDef> experiments) {
    public ExecutionPlan {
        experiments = experiments == null ? List.of() : List.copyOf(experiments);
        nodes = List.copyOf(nodes);
        interceptors = List.copyOf(interceptors);
    }
}
