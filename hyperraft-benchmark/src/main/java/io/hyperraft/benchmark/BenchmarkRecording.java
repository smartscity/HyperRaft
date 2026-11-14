package io.hyperraft.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import jdk.jfr.Configuration;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;

/**
 * Owns one bounded, opt-in measured-phase JFR recording and its raw export.
 *
 * <p>No recorder is created by ordinary tests or benchmark invocations. Closing
 * retains the raw JFR before exporting; export failure cannot erase the recording.
 * Export streams records with a hard limit and explicitly reports truncation.
 */
final class BenchmarkRecording implements AutoCloseable {
    private final Recording recording;
    private final Path file;
    private boolean closed;

    private BenchmarkRecording(Recording recording, Path file) {
        this.recording = recording;
        this.file = file;
    }

    static BenchmarkRecording start(Path output) throws Exception {
        return start(output, true);
    }

    /**
     * Records explicit stage boundaries without asynchronous method sampling.
     *
     * <p>The general profile can interact with a native engine's signal-based
     * diagnostics. Stage comparisons therefore use an empty settings base and
     * enable only the observations needed for correlation and interference checks.
     */
    static BenchmarkRecording startStages(Path output) throws Exception {
        return start(output, false);
    }

    /**
     * Rejects unsupported account trace layouts before any native workload starts.
     *
     * <p>Agent-free SBE uses its separate matched matrix. The current request-ID
     * parser observes only LEGACY bytes and must never publish partial SBE stages.
     */
    static void requireSupportedAccountDiagnostics() {
        if (Boolean.getBoolean("hyperraft.diagnostics")
                && AccountBenchmarkCodecs.metadata().get("codec").equals("SBE")) {
            throw new IllegalArgumentException("SBE account stage diagnostics are unsupported; use the agent-free matched matrix");
        }
    }

    private static BenchmarkRecording start(Path output, boolean profile) throws Exception {
        requireSupportedAccountDiagnostics();
        if (!Boolean.getBoolean("hyperraft.diagnostics")) {
            return new BenchmarkRecording(null, null);
        }
        if (output == null) {
            throw new IllegalArgumentException("diagnostic recording needs an artifact directory");
        }
        Files.createDirectories(output.getParent());
        Recording recording = profile
                ? new Recording(Configuration.getConfiguration("profile")) : new Recording();
        try {
            if (Boolean.getBoolean("benchmark.atomicWriteProbes")) {
                io.hyperraft.benchmark.diagnostics.AtomicWriteProbe.initialize();
                recording.enable("io.hyperraft.AtomicWriteProbe").withThreshold(Duration.ZERO).withoutStackTrace();
                // Startup qualification requires presence, including fast class loads.
                // A positive duration filter cannot distinguish fast from missing work.
                recording.enable("jdk.ClassLoad").withThreshold(Duration.ZERO).withoutStackTrace();
                recording.enable("jdk.Compilation").withThreshold(Duration.ofMillis(1)).withoutStackTrace();
            }
            // The profile preset includes process environment/property inventories.
            // Public performance evidence needs explicit environment metadata only.
            recording.disable("jdk.InitialEnvironmentVariable");
            recording.disable("jdk.InitialSystemProperty");
            recording.disable("jdk.SystemProcess");
            recording.setMaxSize(256L * 1024 * 1024);
            recording.setToDisk(true);
            recording.setDestination(output);
            recording.setDumpOnExit(true);
            if (Boolean.getBoolean("benchmark.normalWriteProbes")) {
                recording.enable("io.hyperraft.NormalWriteProbe").withThreshold(Duration.ZERO).withoutStackTrace();
            }
            if (Boolean.getBoolean("benchmark.replicationProbes")) {
                recording.enable("io.hyperraft.PeerReplicationProbe").withThreshold(Duration.ZERO).withoutStackTrace();
            }
            if (Boolean.getBoolean("benchmark.sendPathProbes")) {
                recording.enable("io.hyperraft.SendPathProbe").withThreshold(Duration.ZERO).withoutStackTrace();
                recording.enable("io.hyperraft.OutboundPublication").withThreshold(Duration.ZERO).withoutStackTrace();
            }
            recording.enable("io.hyperraft.AccountStage").withThreshold(Duration.ZERO).withoutStackTrace();
            recording.enable("io.hyperraft.WriteStage").withThreshold(Duration.ZERO).withoutStackTrace();
            recording.enable("io.hyperraft.DiagnosticSpan").withThreshold(Duration.ZERO).withoutStackTrace();
            for (String event : new String[] {"jdk.JavaMonitorEnter", "jdk.JavaMonitorWait",
                    "jdk.ThreadPark", "jdk.FileRead", "jdk.FileWrite"}) {
                recording.enable(event).withThreshold(Duration.ofMillis(1)).withStackTrace();
            }
            recording.enable("jdk.SafepointBegin").withThreshold(Duration.ZERO);
            recording.enable("jdk.GCPhasePause").withThreshold(Duration.ZERO);
            recording.start();
            return new BenchmarkRecording(recording, output);
        } catch (Exception failure) {
            recording.close();
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        if (recording == null || closed) {
            return;
        }
        closed = true;
        Map<String, String> settings = Map.copyOf(recording.getSettings());
        try {
            // A configured destination is dumped and closed by stop itself.
            recording.stop();
        } finally {
            recording.close();
        }
        export(file, settings);
    }

    static void export(Path file, Map<String, String> settings) throws IOException {
        long count = 0;
        boolean truncated = false;
        Map<String, Long> types = new LinkedHashMap<>();
        try (var input = new RecordingFile(file);
             var output = Files.newBufferedWriter(file.resolveSibling(file.getFileName() + ".jsonl"))) {
            while (input.hasMoreEvents()) {
                RecordedEvent event = input.readEvent();
                String type = event.getEventType().getName();
                types.merge(type, 1L, Long::sum);
                if (!type.startsWith("io.hyperraft.") && !type.equals("jdk.JavaMonitorEnter")
                        && !type.equals("jdk.JavaMonitorWait") && !type.equals("jdk.ThreadPark")
                        && !type.equals("jdk.GCPhasePause") && !type.equals("jdk.SafepointBegin")
                        && !type.equals("jdk.FileRead") && !type.equals("jdk.FileWrite")
                        && !type.equals("jdk.ClassLoad") && !type.equals("jdk.Compilation")) {
                    continue;
                }
                if (++count > 2_000_000) {
                    truncated = true;
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("type", type);
                row.put("time", event.getStartTime().toString());
                row.put("durationNanos", event.getDuration().toNanos());
                row.put("thread", event.getThread() == null ? "" : event.getThread().getJavaName());
                row.put("threadId", event.getThread() == null ? -1 : event.getThread().getJavaThreadId());
                for (var field : event.getFields()) {
                    String name = field.getName();
                    if (name.equals("startTime") || name.equals("duration")
                            || name.equals("eventThread") || name.equals("stackTrace")) {
                        continue;
                    }
                    Object value = event.getValue(name);
                    if (value instanceof String || value instanceof Number || value instanceof Boolean) {
                        row.put(name, value);
                    } else if (value instanceof jdk.jfr.consumer.RecordedClass recordedClass) {
                        row.put(name, recordedClass.getName());
                    } else if (value instanceof jdk.jfr.consumer.RecordedThread recordedThread) {
                        row.put(name, recordedThread.getJavaName());
                    }
                }
                if (event.getStackTrace() != null) {
                    row.put("stack", event.getStackTrace().getFrames().stream().limit(8)
                            .map(frame -> frame.getMethod().getType().getName() + "."
                                    + frame.getMethod().getName()).toList());
                }
                output.write(BenchmarkReporter.json(row));
                output.newLine();
            }
        }
        Files.writeString(file.resolveSibling(file.getFileName() + ".metadata.json"),
                BenchmarkReporter.json(Map.of("exportedEvents", Math.min(count, 2_000_000),
                        "exportTruncated", truncated, "eventTypes", types,
                        "recordingMaxBytes", 256L * 1024 * 1024,
                        "coverageRequiresRequestAccounting", true,
                        "observedSettings", settings,
                        "processId", ProcessHandle.current().pid(),
                        "startupClassLoadObservation", Map.of(
                                "schema", 1,
                                "enabled", Boolean.parseBoolean(settings.get("jdk.ClassLoad#enabled")),
                                "threshold", settings.getOrDefault("jdk.ClassLoad#threshold", "UNSET"),
                                "scope", "Class loading only; not proof of all initialization"))) + "\n");
    }
}
