package io.hyperraft.benchmark;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Samples selected live Java threads just outside the process counter window.
 *
 * <p>Each group is reported only if every observed identity has valid counters
 * in both samples. Threads that start and finish between samples are invisible.
 * These partial CPU totals cannot replace process CPU or attribute a Raft stage.
 */
record MatrixThreadCpu(Map<Worker, Long> samples) {
    private static final List<String> GROUPS = List.of("driver", "node1", "node2", "node3", "node4", "state", "aeron");
    private static final Pattern NODE = Pattern.compile("hyperraft-node-[1-3]-(state-[0-9]+|[1-4])");

    MatrixThreadCpu {
        samples = Map.copyOf(samples);
    }

    static MatrixThreadCpu capture() {
        try {
            var bean = ManagementFactory.getThreadMXBean();
            var counters = new LinkedHashMap<Worker, Long>();
            if (bean.isThreadCpuTimeSupported() && bean.isThreadCpuTimeEnabled()) {
                for (var info : bean.getThreadInfo(bean.getAllThreadIds(), 0)) {
                    if (info != null) {
                        var worker = new Worker(info.getThreadId(), info.getThreadName());
                        if (worker.group() != null) {
                            counters.put(worker, bean.getThreadCpuTime(worker.id()));
                        }
                    }
                }
            }
            return new MatrixThreadCpu(counters);
        } catch (UnsupportedOperationException | SecurityException unavailable) {
            return new MatrixThreadCpu(Map.of());
        }
    }

    Map<String, Object> delta(MatrixThreadCpu after) {
        var result = new LinkedHashMap<String, Object>();
        for (String group : GROUPS) {
            result.put(group, difference(group, after));
        }
        return result;
    }

    private Object difference(String group, MatrixThreadCpu after) {
        long nanos = 0;
        int count = 0;
        for (var entry : samples.entrySet()) {
            if (group.equals(entry.getKey().group())) {
                long before = entry.getValue();
                long end = after.samples.getOrDefault(entry.getKey(), -1L);
                if (before < 0 || end < before) {
                    return "UNKNOWN";
                }
                nanos += end - before;
                count++;
            }
        }
        if (count == 0 || count != after.samples.keySet().stream().filter(w -> group.equals(w.group())).count()) {
            return "UNKNOWN";
        }
        return nanos;
    }

    record Worker(long id, String name) {
        String group() {
            if (name.equals("main")) {
                return "driver";
            }
            var node = NODE.matcher(name);
            if (node.matches()) {
                String suffix = node.group(1);
                return suffix.startsWith("state-") ? "state" : "node" + suffix;
            }
            return name.toLowerCase(Locale.ROOT).contains("aeron") ? "aeron" : null;
        }
    }
}
