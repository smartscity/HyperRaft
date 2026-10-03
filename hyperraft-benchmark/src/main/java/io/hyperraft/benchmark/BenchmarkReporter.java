package io.hyperraft.benchmark;

import com.sun.management.OperatingSystemMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes one raw JSON record per iteration and a median-only comparison summary. */
public final class BenchmarkReporter {
    private final Path directory;
    private final Map<String, Object> environment;
    private final List<BenchmarkResult> results = new ArrayList<>();

    public BenchmarkReporter(Path base, String mode) throws IOException {
        directory = base.resolve(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(java.time.ZoneOffset.UTC).format(Instant.now()) + "-" + mode);
        Files.createDirectories(directory.resolve("raw"));
        environment = environment(directory);
        write(directory.resolve("environment.json"), environment);
    }

    public Path directory() { return directory; }

    public void add(BenchmarkResult result) throws IOException {
        results.add(result);
        String name = result.scenario().name().replaceAll("[^A-Za-z0-9_-]", "_");
        write(directory.resolve("raw").resolve(name + "-" + result.iteration() + ".json"),
                result);
        finish(false);
    }

    public void finish(boolean formal) throws IOException {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("environment", environment);
        summary.put("iterations", results);
        Map<String, BenchmarkResult> medians = medians();
        summary.put("medianResults", medians);
        List<BenchmarkResult> invalid = results.stream()
                .filter(result -> !result.valid()).toList();
        summary.put("invalidIterations", invalid);
        double sustainable = BenchmarkMain.stableMedianTps(results, "capacity");
        summary.put("sustainableTps", sustainable > 0 ? sustainable : "UNKNOWN");
        summary.put("regressionWarnings", List.of());
        summary.put("regressionThresholds", Map.of("tpsDecreasePercent", 10,
                "p99IncreasePercent", 15, "cpuIncreasePercent", 15,
                "allocationIncreasePercent", 20));
        write(directory.resolve("summary.json"), summary);
        StringBuilder markdown = new StringBuilder("# HyperRaft Baseline\n\n")
                .append("Environment: `").append(environment.get("environmentFingerprint"))
                .append("`\n\n")
                .append("| Scenario | Nodes | Groups | Payload | Clients | Inflight | TPS | P50 µs | P95 µs | P99 µs | P99.9 µs | Valid |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|\n");
        for (BenchmarkResult r : medians.values()) {
            BenchmarkScenario s = r.scenario();
            markdown.append('|').append(s.name()).append('|').append(s.nodes())
                    .append('|').append(s.groups()).append('|').append(s.payloadBytes())
                    .append('|').append(s.clients()).append('|').append(s.inflight())
                    .append('|').append(String.format(java.util.Locale.ROOT, "%.2f", r.successfulTps()))
                    .append('|').append(r.p50Nanos() / 1000)
                    .append('|').append(r.p95Nanos() / 1000)
                    .append('|').append(r.p99Nanos() / 1000)
                    .append('|').append(r.p999Nanos() / 1000)
                    .append('|').append(r.valid()).append("|\n");
        }
        markdown.append("\nStorage: FileLogStorage force(true) on temporary file and directory per append/commit; quorum is majority.\n")
                .append("Diagnostic stage latency and Aeron byte counters: UNKNOWN (not instrumented).\n")
                .append("Sustainable TPS: ").append(sustainable > 0 ? sustainable : "UNKNOWN")
                .append(". The capacity point must satisfy all three stability checks.\n");
        for (BenchmarkResult result : results) {
            if (!result.scenario().name().startsWith("soak")) continue;
            markdown.append("\n## 30-minute soak windows\n\n")
                    .append("| Window | Success TPS | P99 µs | Heap start | Heap end | Pending max | Apply backlog max | Apply queue max | GC count |\n")
                    .append("|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
            for (BenchmarkResult.WindowMetric window : result.windows()) {
                markdown.append('|').append(window.window()).append('|')
                        .append(String.format(java.util.Locale.ROOT, "%.2f",
                                window.successfulTps()))
                        .append('|').append(window.p99Nanos() / 1000)
                        .append('|').append(window.heapStartBytes())
                        .append('|').append(window.heapEndBytes())
                        .append('|').append(window.maxPendingWrites())
                        .append('|').append(window.maxApplyBacklog())
                        .append('|').append(window.maxApplyQueueDepth())
                        .append('|').append(window.gcCount()).append("|\n");
            }
        }
        Files.writeString(directory.resolve("summary.md"), markdown);
        if (formal && !results.isEmpty() && invalid.stream()
                .allMatch(BenchmarkMain::expectedOverload)) {
            write(Path.of("benchmark-baseline.json"), Map.of(
                    "status", invalid.isEmpty() ? "COMPLETE" : "COMPLETE_WITH_OVERLOAD_INVALID",
                    "gitCommit", environment.get("gitCommit"),
                    "environmentFingerprint", environment.get("environmentFingerprint"),
                    "scenarios", results.stream().map(r -> r.scenario().name())
                            .distinct().toList(), "results", medians,
                    "invalidOverloadIterations", invalid));
        }
    }

    private Map<String, BenchmarkResult> medians() {
        Map<String, List<BenchmarkResult>> byName = new LinkedHashMap<>();
        for (BenchmarkResult result : results) {
            if (result.valid()) {
                byName.computeIfAbsent(result.scenario().name(), ignored -> new ArrayList<>())
                        .add(result);
            }
        }
        Map<String, BenchmarkResult> medians = new LinkedHashMap<>();
        byName.forEach((name, values) -> {
            if (values.size() != values.getFirst().scenario().iterations()) return;
            values.sort(Comparator.comparingDouble(BenchmarkResult::successfulTps));
            medians.put(name, values.get(values.size() / 2));
        });
        return medians;
    }

    private static Map<String, Object> environment(Path output) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("timestamp", Instant.now().toString());
        data.put("gitCommit", command("git", "rev-parse", "HEAD"));
        data.put("gitBranch", command("git", "branch", "--show-current"));
        data.put("gitDirty", !command("git", "status", "--porcelain").isBlank());
        data.put("jdkVersion", System.getProperty("java.version", "UNKNOWN"));
        data.put("jvmArguments", ManagementFactory.getRuntimeMXBean().getInputArguments());
        data.put("os", System.getProperty("os.name", "UNKNOWN") + " "
                + System.getProperty("os.version", "UNKNOWN"));
        String model = command("sysctl", "-n", "machdep.cpu.brand_string");
        data.put("cpuModel", model.isBlank() ? "UNKNOWN" : model);
        data.put("cpuCores", Runtime.getRuntime().availableProcessors());
        data.put("memoryBytes", ManagementFactory.getOperatingSystemMXBean()
                instanceof OperatingSystemMXBean os ? os.getTotalMemorySize() : "UNKNOWN");
        try {
            FileStore store = Files.getFileStore(output);
            data.put("filesystem", store.type());
            data.put("disk", store.name());
        } catch (IOException exception) {
            data.put("filesystem", "UNKNOWN");
            data.put("disk", "UNKNOWN");
        }
        data.put("aeronVersion", "1.51.0");
        data.put("gradleVersion", System.getProperty("benchmark.gradleVersion", "UNKNOWN"));
        data.put("storageSyncMode", "force(true) file + directory");
        data.put("fsyncPolicy", "each append, suffix replacement and commit");
        data.put("replicaCount", "per scenario");
        data.put("quorum", "majority of scenario node count");
        data.put("electionTimeoutPolicy", "3-6s below 100 Groups; 30-60s at 100 Groups; 100ms heartbeat");
        data.put("warmupPolicy", "at most 8 inflight; open-loop target capped at 4 TPS");
        data.put("nodeCount", "per scenario");
        data.put("groupCount", "per scenario");
        data.put("payloadBytes", "per scenario");
        data.put("clientThreads", "per scenario");
        data.put("inflight", "per scenario");
        data.put("threadCount", ManagementFactory.getThreadMXBean().getThreadCount());
        data.put("environmentFingerprint", data.get("os") + "/" + data.get("cpuModel")
                + "/" + data.get("cpuCores") + "/" + data.get("memoryBytes") + "/"
                + data.get("jdkVersion") + "/" + data.get("filesystem"));
        return data;
    }

    private static String command(String... args) {
        try {
            Process process = new ProcessBuilder(args).redirectErrorStream(true).start();
            String result = new String(process.getInputStream().readAllBytes(),
                    StandardCharsets.UTF_8).trim();
            return process.waitFor() == 0 ? result : "UNKNOWN";
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return "UNKNOWN";
        }
    }

    private static void write(Path path, Object value) throws IOException {
        Files.writeString(path, json(value) + "\n", StandardCharsets.UTF_8);
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Enum<?>) return json(value.toString());
        if (value instanceof CharSequence string) {
            return "\"" + string.toString().replace("\\", "\\\\")
                    .replace("\"", "\\\"").replace("\n", "\\n")
                    .replace("\r", "\\r") + "\"";
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder text = new StringBuilder("{");
            for (var entry : map.entrySet()) {
                if (text.length() > 1) text.append(',');
                text.append(json(entry.getKey().toString())).append(':').append(json(entry.getValue()));
            }
            return text.append('}').toString();
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder text = new StringBuilder("[");
            for (Object item : iterable) {
                if (text.length() > 1) text.append(',');
                text.append(json(item));
            }
            return text.append(']').toString();
        }
        if (value.getClass().isRecord()) {
            Map<String, Object> fields = new LinkedHashMap<>();
            for (RecordComponent component : value.getClass().getRecordComponents()) {
                try {
                    Object field = component.getAccessor().invoke(value);
                    if (field instanceof Number number && number.doubleValue() == -1
                            && (component.getName().equals("gcPauseMaxMillis")
                            || component.getName().equals("processCpuPercent")
                            || component.getName().equals("allocatedBytes")
                            || component.getName().equals("allocationBytesPerSecond"))) {
                        field = "UNKNOWN";
                    }
                    fields.put(component.getName(), field);
                } catch (ReflectiveOperationException exception) {
                    throw new IllegalStateException(exception);
                }
            }
            return json(fields);
        }
        return json(value.toString());
    }
}
