package com.ximad.prism.builtin;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.plugin.IPipelineInterceptor;

/** Opt in to candidate snapshots. Timing and status always belong to the executor. */
public class PerformanceInterceptor implements IPipelineInterceptor {
    @Override
    public int order() { return 0; }

    @Override
    public void preExecute(PipelineStage stage, RecContext ctx) {
        ctx.getTrace().captureInput(stage, ctx.getCandidates());
    }
}
