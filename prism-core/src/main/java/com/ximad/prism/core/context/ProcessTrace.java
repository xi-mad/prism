package com.ximad.prism.core.context;

import com.ximad.prism.core.model.RecommendItem;
import com.ximad.prism.engine.ExecutionStatus;
import com.ximad.prism.engine.PipelineStage;
import org.slf4j.helpers.MessageFormatter;

import java.time.LocalDateTime;
import java.util.*;

public class ProcessTrace {
    public record Decision(String node, String action, int position, double score, String detail) {}

    private final Map<String, StageMetrics> nodes = Collections.synchronizedMap(new LinkedHashMap<>());
    private final List<String> globalLogs = Collections.synchronizedList(new ArrayList<>());
    private final Map<PipelineStage, StageMetrics> latest = new EnumMap<>(PipelineStage.class);
    private final Map<String, List<Decision>> explain = new LinkedHashMap<>();

    public Map<String, StageMetrics> getNodes() { return nodes; }
    public List<String> getGlobalLogs() { return globalLogs; }
    public Map<String, List<Decision>> getExplain() { return explain; }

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

    public void recordPlugin(PipelineStage stage, String pluginName, long latencyMs, int currentSize) {
        var stageMetrics = current(stage);
        if (stageMetrics != null) {
            var pm = stageMetrics.getOrCreatePlugin(pluginName);
            pm.latency = latencyMs;
            pm.currentSize = currentSize;
        }
    }

    public void log(PipelineStage stage, String format, Object... args) {
        var metrics = current(stage);
        if (metrics == null) return;
        String message = MessageFormatter.arrayFormat(format, args).getMessage();
        if (PluginContext.CURRENT_PLUGIN_NAME.isBound()) {
            metrics.getOrCreatePlugin(PluginContext.CURRENT_PLUGIN_NAME.get()).addLog(message);
        } else {
            metrics.addLog(message);
        }
    }

    public void log(String format, Object... args) {
        globalLogs.add(timestamped(MessageFormatter.arrayFormat(format, args).getMessage()));
    }

    public String printSummary() {
        var sb = new StringBuilder("Pipeline Funnel: ");
        nodes.forEach((s, m) -> sb.append(String.format("[%s %s: %dms, %d->%d] ",
                s, m.status, m.duration, m.inputCount, m.outputCount)));
        return sb.toString();
    }

    private static String timestamped(String msg) {
        var now = LocalDateTime.now();
        return String.format("[%tF %tT] %s", now, now, msg);
    }

    public static class StageMetrics {
        private final PipelineStage stage;
        private final LocalDateTime now = LocalDateTime.now();
        private final long startTime = System.currentTimeMillis();
        private final long startedNanos = System.nanoTime();
        private long duration;
        private int inputCount;
        private int outputCount;
        private boolean captureIds;
        private ExecutionStatus status = ExecutionStatus.SUCCESS;
        private List<String> inputIds = new ArrayList<>();
        private List<String> outputIds = new ArrayList<>();
        private final Map<String, PluginMetrics> plugins = Collections.synchronizedMap(new LinkedHashMap<>());
        private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

        public StageMetrics(PipelineStage stage) { this.stage = stage; }

        public PipelineStage getStage() { return stage; }
        public LocalDateTime getNow() { return now; }
        public long getStartTime() { return startTime; }
        public long getDuration() { return duration; }
        public int getInputCount() { return inputCount; }
        public int getOutputCount() { return outputCount; }
        public ExecutionStatus getStatus() { return status; }
        public void setStatus(ExecutionStatus status) { this.status = status; }
        public List<String> getInputIds() { return inputIds; }
        public List<String> getOutputIds() { return outputIds; }
        public Map<String, PluginMetrics> getPlugins() { return plugins; }
        public List<String> getLogs() { return logs; }

        public PluginMetrics getOrCreatePlugin(String name) {
            return plugins.computeIfAbsent(name, PluginMetrics::new);
        }

        public void addLog(String msg) { logs.add(timestamped(msg)); }
    }

    public static class PluginMetrics {
        private final String name;
        private ExecutionStatus status = ExecutionStatus.SUCCESS;
        private long latency;
        private int currentSize;
        private final List<String> logs = Collections.synchronizedList(new ArrayList<>());

        public PluginMetrics(String name) { this.name = name; }

        public String getName() { return name; }
        public ExecutionStatus getStatus() { return status; }
        public void setStatus(ExecutionStatus status) { this.status = status; }
        public long getLatency() { return latency; }
        public int getCurrentSize() { return currentSize; }
        public List<String> getLogs() { return logs; }

        public void addLog(String msg) { logs.add(timestamped(msg)); }
    }
}
