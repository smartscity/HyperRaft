package io.hyperraft.benchmark;

import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import com.sun.management.UnixOperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Samples cumulative resources of this JVM for separate per-process deltas.
 *
 * <p>Unknown counters are -1. Process monotonic clocks are compared only within
 * that process; no clock synchronization between machines is assumed.
 */
final class ProcessTelemetry {
    private ProcessTelemetry() {
    }

    static Map<String, Long> capture() {
        Map<String, Long> result = new LinkedHashMap<>();
        result.put("monotonicNanos", System.nanoTime());
        var os = ManagementFactory.getOperatingSystemMXBean();
        result.put("cpuNanos", os instanceof OperatingSystemMXBean extended
                ? extended.getProcessCpuTime() : -1L);
        result.put("openFiles", os instanceof UnixOperatingSystemMXBean unix
                ? unix.getOpenFileDescriptorCount() : -1L);
        result.put("cpuCores", (long) Runtime.getRuntime().availableProcessors());
        var threads = ManagementFactory.getThreadMXBean();
        result.put("threads", (long) threads.getThreadCount());
        result.put("allocatedBytes", threads instanceof ThreadMXBean extended
                && extended.isThreadAllocatedMemorySupported()
                && extended.isThreadAllocatedMemoryEnabled()
                ? extended.getTotalThreadAllocatedBytes() : -1L);
        result.put("heapBytes", ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        long gcCount = 0;
        long gcMillis = 0;
        for (var gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, gc.getCollectionCount());
            gcMillis += Math.max(0, gc.getCollectionTime());
        }
        result.put("gcCount", gcCount);
        result.put("gcMillis", gcMillis);
        return Map.copyOf(result);
    }
}
