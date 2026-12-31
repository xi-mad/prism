package com.ximad.prism.demo;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.plugin.IPipelineInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

@Component("Exposure")
public class ExposureInterceptor implements IPipelineInterceptor {
    private static final Logger log = LoggerFactory.getLogger(ExposureInterceptor.class);

    @Override
    public int order() { return 10; }

    @Override
    public void preExecute(PipelineStage stage, RecContext ctx) {
        if (stage == PipelineStage.PROFILE) {
            String userId = ctx.getRequest().userId();
            List<String> mockHistory = "alice".equals(userId) ? List.of("item-1") : List.of("item-2");
            ctx.setExposureHistory(mockHistory);
            ctx.getTrace().log(stage, "Loaded {} exposure records for user: {}", mockHistory.size(), userId);
        }
    }

    @Override
    public void onSuccess(RecContext ctx) {
        var items = ctx.getCandidates();
        if (items.isEmpty()) return;
        var ids = items.stream().map(RecommendItem::getId).toList();
        log.info("[Exposure] Recording {} items for user {}: {}", ids.size(), ctx.getRequest().userId(), ids);
        ctx.getTrace().log("Successfully recorded {} items to exposure cache", ids.size());
    }
}
