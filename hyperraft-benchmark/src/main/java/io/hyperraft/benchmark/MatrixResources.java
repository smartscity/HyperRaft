package io.hyperraft.benchmark;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Captures process counters with explicit scope and unsupported-value handling.
 *
 * <p>Total allocation includes terminated threads. Linux I/O is process-wide;
 * no main-thread context-switch counter is mislabelled as a JVM total. Snapshots
 * bracket the driver only, including the three embedded replicas and driver.
 */
final class MatrixResources {
    private MatrixResources() {}

    static void enableAllocation() {
        if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean
                && bean.isThreadAllocatedMemorySupported() && !bean.isThreadAllocatedMemoryEnabled()) {
            bean.setThreadAllocatedMemoryEnabled(true);
        }
    }

    static Map<String, Object> capture() {
        var result = new LinkedHashMap<String, Object>();
        result.put("nanoTime", System.nanoTime());
        var os = ManagementFactory.getOperatingSystemMXBean();
        result.put("processCpuNanos", os instanceof com.sun.management.OperatingSystemMXBean bean
                ? known(bean.getProcessCpuTime()) : "UNKNOWN");
        var threads = ManagementFactory.getThreadMXBean();
        result.put("allocatedBytes", threads instanceof com.sun.management.ThreadMXBean bean
                && bean.isThreadAllocatedMemoryEnabled() ? known(bean.getTotalThreadAllocatedBytes()) : "UNKNOWN");
        long count = 0;
        long time = 0;
        for (var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector.getCollectionCount() < 0 || collector.getCollectionTime() < 0) {
                count = -1;
                time = -1;
                break;
            }
            count += collector.getCollectionCount();
            time += collector.getCollectionTime();
        }
        result.put("gcCount", known(count));
        result.put("gcMillis", known(time));
        try {
            for (var line : Files.readAllLines(Path.of("/proc/self/io"))) {
                var parts = line.split(":\\s*");
                result.put("linuxIo_" + parts[0], Long.parseLong(parts[1]));
            }
        } catch (Exception unavailable) {
            result.put("linuxIo", "UNKNOWN");
        }
        return result;
    }

    static Map<String, Object> delta(Map<String, Object> before, Map<String, Object> after) {
        var result = new LinkedHashMap<String, Object>();
        before.forEach((key, value) -> {
            Object end = after.get(key);
            result.put(key, value instanceof Number start && end instanceof Number finish
                    && finish.longValue() >= start.longValue()
                    ? finish.longValue() - start.longValue() : "UNKNOWN");
        });
        return result;
    }

    private static Object known(long value) {
        return value < 0 ? "UNKNOWN" : value;
    }
}
