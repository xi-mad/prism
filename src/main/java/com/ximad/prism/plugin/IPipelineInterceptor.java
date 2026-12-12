package com.ximad.prism.plugin;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.engine.PipelineStage;

/**
 * 流水线拦截器接口
 */
public interface IPipelineInterceptor {
    /**
     * 阶段执行前
     */
    default void preExecute(PipelineStage stage, RecContext ctx) {}

    /**
     * 仅在阶段执行成功后调用
     */
    default void postExecute(PipelineStage stage, RecContext ctx) {}

    /** Runs after every stage and its post-execution hooks have succeeded. */
    default void onSuccess(RecContext ctx) {}
}
