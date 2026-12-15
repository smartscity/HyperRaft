package io.hyperraft.benchmark;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Captures measurement provenance outside timed request processing.
 *
 * <p>Storage is inspected at the actual data root. Missing evidence stays
 * UNKNOWN; operator IDs complement observed hardware rather than replacing it.
 */
final class BenchmarkEnvironment {
    private BenchmarkEnvironment() {
    }

    static Map<String, Object> capture(Path dataRoot) {
        return capture(dataRoot, BenchmarkEngine.HYPERRAFT);
    }

    static Map<String, Object> capture(Path dataRoot, BenchmarkEngine engine) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("measurementVersion", "counter-native-rpc-v3");
        data.put("appendBatchEntries", Integer.getInteger("benchmark.append.entries", 32));
        data.put("appendBatchWaitNanos", Long.getLong("benchmark.append.waitNanos", 0L));
        data.put("physicalObservation", Boolean.getBoolean("benchmark.observe"));
        data.put("diagnosticRecording", Boolean.getBoolean("hyperraft.diagnostics"));
        data.put("timestamp", Instant.now().toString());
        data.put("gitCommit", command("git", "rev-parse", "HEAD"));
        String status = command("git", "status", "--porcelain");
        data.put("gitDirty", status.equals("UNKNOWN") ? "UNKNOWN" : !status.isBlank());
        data.put("jdkVersion", System.getProperty("java.runtime.version", "UNKNOWN"));
        data.put("jdkVendor", System.getProperty("java.vendor", "UNKNOWN"));
        data.put("jvmArguments", ManagementFactory.getRuntimeMXBean().getInputArguments());
        data.put("os", System.getProperty("os.name", "UNKNOWN") + " "
                + System.getProperty("os.version", "UNKNOWN"));
        data.put("architecture", System.getProperty("os.arch", "UNKNOWN"));
        data.put("cpuModel", cpuModel());
        data.put("cpuCores", Runtime.getRuntime().availableProcessors());
        data.put("memoryBytes", ManagementFactory.getOperatingSystemMXBean()
                instanceof OperatingSystemMXBean os ? os.getTotalMemorySize() : "UNKNOWN");
        try {
            var store = Files.getFileStore(dataRoot);
            data.put("filesystem", store.type());
            data.put("disk", store.name());
            data.put("diskTotalBytes", store.getTotalSpace());
            data.put("diskUsableBytes", store.getUsableSpace());
        } catch (IOException failure) {
            data.put("filesystem", "UNKNOWN");
            data.put("disk", "UNKNOWN");
            data.put("diskTotalBytes", "UNKNOWN");
            data.put("diskUsableBytes", "UNKNOWN");
        }
        data.put("dataDirectory", dataRoot.toAbsolutePath().toString());
        data.put("hardwareId", setting("BENCHMARK_HARDWARE_ID"));
        data.put("environmentId", setting("BENCHMARK_ENVIRONMENT_ID"));
        data.put("storageId", setting("BENCHMARK_STORAGE_ID"));
        data.put("runnerClass", setting("BENCHMARK_RUNNER_CLASS"));
        data.put("aeronVersion", "1.51.0");
        data.put("gradleVersion", System.getProperty("benchmark.gradleVersion", "UNKNOWN"));
        data.put("topology", "same-jvm-loopback-udp");
        data.put("isolation", "shared-client-server-cpu");
        data.put("storageSyncMode", engine == BenchmarkEngine.HYPERRAFT
                && Boolean.getBoolean("hyperraft.experimental.journalV2")
                ? "checksummed-publication-journal-v2"
                : "segmented-wal-force-and-atomic-durable-metadata-v1");
        data.put("consistency", "majority-durable-commit-and-leader-apply");
        data.put("businessStateMachine", "counter-increment-v1");
        data.put("readMode", "NO_READS");
        data.put("segmentBytes", io.hyperraft.storage.config.StorageConfig.DEFAULT_SEGMENT_BYTES);
        data.put("typedWriteSettings", "applyStripes=scenario;batch=64;pending=256;timeout=30s");
        data.put("electionTimeoutPolicy", "3-6s below 100 Groups;30-60s otherwise;heartbeat=100ms");
        data.put("warmupPolicy", "inflight<=8;openTarget<=4TPS;route-priming-excluded");
        data.put("latencyPolicy", "success-only;open=intended-send;closed=execute;drain-in-TPS");
        data.put("histogramPolicy", "log2-128-bins;lower-bound;exact-max;v2");
        data.putAll(engine.metadata());
        data.put("environmentFingerprint", data.get("os") + "/" + data.get("cpuModel")
                + "/" + data.get("cpuCores") + "/" + data.get("memoryBytes") + "/"
                + data.get("jdkVersion") + "/" + data.get("filesystem"));
        return data;
    }

    private static String setting(String name) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? "UNKNOWN" : value;
    }

    private static String cpuModel() {
        Path cpu = Path.of("/proc/cpuinfo");
        if (Files.isReadable(cpu)) {
            try (var lines = Files.lines(cpu)) {
                return lines.filter(line -> line.startsWith("model name")
                        || line.startsWith("Hardware"))
                        .map(line -> line.substring(line.indexOf(':') + 1).trim())
                        .filter(line -> !line.isBlank()).findFirst().orElse("UNKNOWN");
            } catch (IOException failure) {
                return "UNKNOWN";
            }
        }
        return command("sysctl", "-n", "machdep.cpu.brand_string");
    }

    private static String command(String... args) {
        Path output = null;
        Process process = null;
        try {
            output = Files.createTempFile("benchmark-metadata-", ".txt");
            process = new ProcessBuilder(args).redirectErrorStream(true)
                    .redirectOutput(output.toFile()).start();
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0
                    || Files.size(output) > 1_048_576) {
                return "UNKNOWN";
            }
            return Files.readString(output, StandardCharsets.UTF_8).trim();
        } catch (IOException | InterruptedException failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return "UNKNOWN";
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            if (output != null) {
                try {
                    Files.deleteIfExists(output);
                } catch (IOException ignored) {
                    // Metadata collection must not disguise an unavailable value.
                }
            }
        }
    }
}
