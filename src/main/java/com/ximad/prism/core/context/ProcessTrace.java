package com.ximad.prism.core.context;

import com.ximad.prism.engine.PipelineStage;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.core.model.RecommendItem;
import lombok.*;
import org.slf4j.helpers.MessageFormatter;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 轻量化执行追踪器 - 支持 [阶段->插件->日志] 的三级追踪架构
 */
@Getter
public class ProcessTrace {

    // 阶段明细 [Stage -> Metrics]
    private final Map<String, StageMetrics> nodes = Collections.synchronizedMap(new LinkedHashMap<>());

    // 全局日志记录
    private final List<String> globalLogs = Collections.synchronizedList(new ArrayList<>());

    @Getter(AccessLevel.NONE)
    private final Map<PipelineStage, StageMetrics> latest = new EnumMap<>(PipelineStage.class);
    private final Map<String, List<Decision>> explain = new LinkedHashMap<>();
    public record Decision(String node, String action, int position, double score, String detail) {}

    public StageMetrics current(PipelineStage stage) { return latest.get(stage); }

    public void merge(ProcessTrace branch) {
        nodes.putAll(branch.nodes);
        globalLogs.addAll(branch.globalLogs);
        branch.explain.forEach((id, decisions) ->
                explain.computeIfAbsent(id, _ -> new ArrayList<>()).addAll(decisions));
    }

    public void decision(String node, RecommendItem item, String action, int position, String detail) {
        explain.computeIfAbsent(item.getId(), _ -> new ArrayList<>())
                .add(new Decision(node, action, position, item.getScore(), detail));
    }

    public void startStage(String id, PipelineStage stage, int inputCount) {
        var metrics = new StageMetrics(stage);
        metrics.inputCount = inputCount;
        nodes.put(id, metrics);
        latest.put(stage, metrics);
    }

    public void captureInput(PipelineStage stage, List<RecommendItem> items) {
        var metrics = current(stage);
        metrics.captureIds = true;
        metrics.inputIds = ids(items);
    }

    public void finishStage(PipelineStage stage, List<RecommendItem> items) {
        var metrics = current(stage);
        metrics.duration = (System.nanoTime() - metrics.startedNanos) / 1_000_000;
        if (metrics.status == ExecutionStatus.SUCCESS || metrics.status == ExecutionStatus.PARTIAL) {
            metrics.outputCount = items.size();
            if (metrics.captureIds) metrics.outputIds = ids(items);
        }
    }

    private static List<String> ids(List<RecommendItem> items) {
        return items == null ? List.of() : items.stream().map(RecommendItem::getId).toList();
    }

    public boolean hasPartialResults() {
        return nodes.values().stream().anyMatch(m -> m.status == ExecutionStatus.PARTIAL);
    }

    /**
     * 记录插件的核心指标（耗时、数量）
     */
    public void recordPlugin(PipelineStage stage, String pluginName, long latencyMs, int currentSize) {
        StageMetrics stageMetrics = current(stage);
        if (stageMetrics != null) {
            PluginMetrics pm = stageMetrics.getOrCreatePlugin(pluginName);
            pm.setLatency(latencyMs);
            pm.setCurrentSize(currentSize);
        }
    }

    /**
     * 记录属于指定阶段的通用日志
     */
    public void log(PipelineStage stage, String format, Object... args) {
        StageMetrics metrics = current(stage);
        if (metrics == null) return;

        // 自动魔法：检查当前线程是否处于某个插件的作用域内
        if (PluginContext.CURRENT_PLUGIN_NAME.isBound()) {
            String pluginName = PluginContext.CURRENT_PLUGIN_NAME.get();
            PluginMetrics pm = metrics.getOrCreatePlugin(pluginName);
            pm.addLog(MessageFormatter.arrayFormat(format, args).getMessage());
        } else {
            // 不在插件内，记录为阶段通用日志
            metrics.addLog(MessageFormatter.arrayFormat(format, args).getMessage());
        }
    }

    /**
     * 记录全局日志
     */
    public void log(String format, Object... args) {
        LocalDateTime now = LocalDateTime.now();
        globalLogs.add(String.format("[%tF %tT] %s", now, now,
                MessageFormatter.arrayFormat(format, args).getMessage()));
    }

    public String printSummary() {
        StringBuilder sb = new StringBuilder("Pipeline Funnel: ");
        nodes.forEach((s, m) -> sb.append(String.format("[%s %s: %dms, %d->%d] ",
                s, m.getStatus(), m.getDuration(), m.getInputCount(), m.getOutputCount())));
        return sb.toString();
    }

    @Data
    @RequiredArgsConstructor
    public static class StageMetrics {
        private final PipelineStage stage;
        private LocalDateTime now = LocalDateTime.now();
        private long startTime = System.currentTimeMillis();
        private long duration;
        private int inputCount;
        private int outputCount;
        @Getter(AccessLevel.NONE)
        private final long startedNanos = System.nanoTime();
        @Getter(AccessLevel.NONE)
        private boolean captureIds;
        private ExecutionStatus status = ExecutionStatus.SUCCESS;

        private List<String> inputIds = new ArrayList<>();
        private List<String> outputIds = new ArrayList<>();

        // 插件指标：使用有序 Map 方便按插件名查找和记录日志
        private final Map<String, PluginMetrics> plugins = Collections.synchronizedMap(new LinkedHashMap<>());
        
        private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

        public PluginMetrics getOrCreatePlugin(String name) {
            return plugins.computeIfAbsent(name, PluginMetrics::new);
        }

        public void addLog(String msg) {
            LocalDateTime now = LocalDateTime.now();
            logs.add(String.format("[%tF %tT] %s", now, now, msg));
        }
    }

    @Data
    @NoArgsConstructor
    public static class PluginMetrics {
        private String name;
        private ExecutionStatus status = ExecutionStatus.SUCCESS;
        private long latency;
        private int currentSize;
        private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

        public PluginMetrics(String name) {
            this.name = name;
        }

        public void addLog(String msg) {
            LocalDateTime now = LocalDateTime.now();
            logs.add(String.format("[%tF %tT] %s", now, now, msg));
        }
    }
}
