package io.hyperraft.benchmark;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persists raw iteration evidence before deriving legacy summaries.
 */
public final class BenchmarkReporter {
    private final Path directory;
    private final Path dataDirectory;
    private final Map<String, Object> environment;
    private final List<BenchmarkResult> results = new ArrayList<>();

    public BenchmarkReporter(Path base, String mode) throws IOException {
        this(base, mode, Path.of(System.getProperty("java.io.tmpdir")));
    }

    public BenchmarkReporter(Path base, String mode, Path dataDirectory) throws IOException {
        this(base, mode, dataDirectory, Map.of());
    }

    BenchmarkReporter(Path base, String mode, Path dataDirectory,
                      Map<String, Object> metadata) throws IOException {
        this.dataDirectory = dataDirectory.toAbsolutePath();
        Files.createDirectories(this.dataDirectory);
        directory = base.resolve(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(java.time.ZoneOffset.UTC).format(Instant.now()) + "-" + mode + "-" + java.util.UUID.randomUUID());
        Files.createDirectories(directory.resolve("raw"));
        environment = BenchmarkEnvironment.capture(this.dataDirectory);
        environment.putAll(metadata);
        write(directory.resolve("environment.json"), environment);
    }

    public Path directory() {
        return directory;
    }

    public Path dataDirectory() {
        return dataDirectory;
    }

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
        markdown.append("\nStorage: segmented WAL force and atomic durable metadata; majority quorum; success after apply.\n")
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

    static void write(Path path, Object value) throws IOException {
        Files.writeString(path, json(value) + "\n", StandardCharsets.UTF_8);
    }

    /**
     * Publishes complete JSON to concurrent readers using a same-directory rename.
     *
     * <p>The calling lifecycle thread owns the temporary file and removes it on
     * failure. Unsupported atomic moves fail startup instead of exposing partial
     * readiness evidence. This visibility guarantee does not imply disk durability.
     */
    static void writeAtomically(Path path, Object value) throws IOException {
        Path temporary = Files.createTempFile(path.toAbsolutePath().getParent(),
                "." + path.getFileName(), ".tmp");
        try {
            write(temporary, value);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Enum<?>) return json(value.toString());
        if (value instanceof CharSequence string) {
            return "\"" + string.toString().replace("\\", "\\\\")
                    .replace("\"", "\\\"").replace("\n", "\\n")
                    .replace("\r", "\\r").replace("\t", "\\t") + "\"";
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
