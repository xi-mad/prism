package com.ximad.prism.plugin;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;

public interface IPipelineInterceptor {
    default int order() { return 0; }
    default void preExecute(PipelineStage stage, RecContext ctx) {}
    default void postExecute(PipelineStage stage, RecContext ctx) {}
    default void onSuccess(RecContext ctx) {}
}
