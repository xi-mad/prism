package com.ximad.prism.engine;

import org.springframework.stereotype.Component;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Bounded cardinality: never use user-supplied node IDs or scenario names as tags. */
@Component
public class PipelineMetrics {
    private final Map<String, Counter> totals = new ConcurrentHashMap<>();
    private static final class Counter {
        final LongAdder calls = new LongAdder();
        final LongAdder nanos = new LongAdder();
    }
    public record Sample(long calls, double totalMs) {}

    public void record(String type, ExecutionStatus status, long start) {
        var counter = totals.computeIfAbsent(type + "." + status, _ -> new Counter());
        counter.nanos.add(System.nanoTime() - start);
        counter.calls.increment();
    }

    public Map<String, Sample> snapshot() {
        var result = new TreeMap<String, Sample>();
        totals.forEach((key, c) -> result.put(key, new Sample(c.calls.sum(), c.nanos.sum() / 1_000_000.0)));
        return result;
    }
}
