package com.ximad.prism.engine;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.plugin.IPipelineInterceptor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Opt in to candidate snapshots. Timing and status always belong to the executor. */
@Component("Performance")
@Order(0)
public class PerformanceInterceptor implements IPipelineInterceptor {
    @Override
    public void preExecute(PipelineStage stage, RecContext ctx) {
        ctx.getTrace().captureInput(stage, ctx.getCandidates());
    }
}
