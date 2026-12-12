package com.ximad.prism.engine;

import com.ximad.prism.core.context.RecContext;
import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.plugin.IPipelineInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 曝光拦截器 - 负责读取历史曝光和记录新的曝光
 */
@Slf4j
@Component("Exposure")
@Order(10) // 在 Performance 之后执行
public class ExposureInterceptor implements IPipelineInterceptor {

    @Override
    public void preExecute(PipelineStage stage, RecContext ctx) {
        // 在进入画像载入或过滤阶段前加载曝光历史
        if (stage == PipelineStage.PROFILE) {
            String userId = ctx.getRequest().userId();
            // 模拟从缓存加载：alice 看过 item-1, bob 看过 item-2
            List<String> mockHistory = "alice".equals(userId) ? 
                    Arrays.asList("item-1") : Arrays.asList("item-2");
            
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
