package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.observability.ClientAttemptTrace;
import io.hyperraft.observability.DiagnosticSpan;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fixed-operation recording acceptance, not a timed performance measurement.
 */
class BenchmarkRecordingTest {
    @Test
    void startupProfileRetainsEveryObservedClassLoadWithoutADurationFilter(@TempDir Path root) throws Exception {
        String previous = System.getProperty("hyperraft.diagnostics");
        String atomic = System.getProperty("benchmark.atomicWriteProbes");
        System.setProperty("hyperraft.diagnostics", "true");
        System.setProperty("benchmark.atomicWriteProbes", "true");
        Path file = root.resolve("startup.jfr");
        var names = List.of(getClass().getName() + "$StartupTypeOne",
                getClass().getName() + "$StartupTypeTwo", getClass().getName() + "$StartupTypeThree");
        try {
            // JUnit discovery may already resolve nested fixture types in its
            // own loader. A separate loader makes this recording test deterministic.
            try (var isolated = new java.net.URLClassLoader(
                    new java.net.URL[] {getClass().getProtectionDomain().getCodeSource().getLocation()}, null);
                 var ignored = BenchmarkRecording.startStages(file)) {
                var active = jdk.jfr.FlightRecorder.getFlightRecorder().getRecordings().stream()
                        .filter(recording -> file.equals(recording.getDestination())).findFirst().orElseThrow();
                assertEquals("true", active.getSettings().get("jdk.ClassLoad#enabled"));
                assertEquals("0 ns", active.getSettings().get("jdk.ClassLoad#threshold"));
                // These are test-only empty types, never business-path preloading.
                for (String name : names) {
                    Class.forName(name, true, isolated);
                }
            }
            var loads = RecordingFile.readAllEvents(file).stream()
                    .filter(event -> event.getEventType().getName().equals("jdk.ClassLoad"))
                    .filter(event -> names.contains(event.getClass("loadedClass").getName())).toList();
            assertEquals(names.size(), loads.size(), "even fast loads must reach the raw recording");
            String exported = Files.readString(file.resolveSibling("startup.jfr.jsonl"));
            for (var event : loads) {
                String name = event.getClass("loadedClass").getName();
                assertTrue(exported.lines().anyMatch(line -> line.contains("\"loadedClass\":\"" + name + "\"")
                                && line.contains("\"durationNanos\":" + event.getDuration().toNanos())),
                        "export must retain the actual duration, including sub-100us loads: " + name);
            }
            String metadata = Files.readString(file.resolveSibling("startup.jfr.metadata.json"));
            assertTrue(metadata.contains("\"exportTruncated\":false"));
            assertTrue(metadata.contains("\"processId\":" + ProcessHandle.current().pid()));
            assertTrue(metadata.contains("\"jdk.ClassLoad#threshold\":\"0 ns\""));
            assertTrue(metadata.contains("\"startupClassLoadObservation\":"));
        } finally {
            restore(previous);
            if (atomic == null) {
                System.clearProperty("benchmark.atomicWriteProbes");
            } else {
                System.setProperty("benchmark.atomicWriteProbes", atomic);
            }
        }
    }

    private static final class StartupTypeOne {
    }

    private static final class StartupTypeTwo {
    }

    private static final class StartupTypeThree {
    }

    @Test
    void stageRecordingHasNoAsynchronousSamplingPreset(@TempDir Path root) throws Exception {
        String previous = System.getProperty("hyperraft.diagnostics");
        System.setProperty("hyperraft.diagnostics", "true");
        Path file = root.resolve("stages.jfr");
        try (var ignored = BenchmarkRecording.startStages(file)) {
            var active = jdk.jfr.FlightRecorder.getFlightRecorder().getRecordings().stream()
                    .filter(recording -> file.equals(recording.getDestination())).findFirst().orElseThrow();
            var settings = active.getSettings();
            assertNotEquals("true", settings.get("jdk.ExecutionSample#enabled"));
            assertNotEquals("true", settings.get("jdk.NativeMethodSample#enabled"));
            assertEquals("true", settings.get("io.hyperraft.AccountStage#enabled"));
            assertEquals("true", settings.get("jdk.FileWrite#enabled"));
            assertEquals("true", settings.get("jdk.GCPhasePause#enabled"));
        } finally {
            restore(previous);
        }
    }

    @Test
    void disabledRecordingCreatesNoArtifact(@TempDir Path root) throws Exception {
        try (var recording = BenchmarkRecording.start(root.resolve("off.jfr"))) {
            assertFalse(DiagnosticSpan.enabled());
        }
        assertFalse(Files.exists(root.resolve("off.jfr")));
    }

    @Test
    void failuresCloseAttemptsAndRestoreThreadBinding(@TempDir Path root) throws Exception {
        String previous = System.getProperty("hyperraft.diagnostics");
        System.setProperty("hyperraft.diagnostics", "true");
        Path file = root.resolve("failures.jfr");
        try {
            try (var recording = BenchmarkRecording.start(file)) {
                assertThrows(IllegalStateException.class, () -> ClientAttemptTrace.execute("g", () -> {
                    ClientAttemptTrace.bind(11);
                    throw new IllegalStateException("controlled failure");
                }));
                ClientAttemptTrace.bind(99);
                var future = new CompletableFuture<String>();
                var observed = ClientAttemptTrace.execute("g", () -> {
                    ClientAttemptTrace.bind(12);
                    return future;
                });
                ClientAttemptTrace.bind(100);
                future.completeExceptionally(new IllegalArgumentException("async failure"));
                assertThrows(java.util.concurrent.CompletionException.class,
                        () -> observed.toCompletableFuture().join());
            }
            var attempts = RecordingFile.readAllEvents(file).stream()
                    .filter(event -> event.getEventType().getName().equals("io.hyperraft.DiagnosticSpan"))
                    .filter(event -> event.getString("stage").equals("CLIENT_EXECUTE")).toList();
            assertEquals(List.of(11L, 12L), attempts.stream()
                    .map(event -> event.getLong("requestId")).sorted().toList());
            assertTrue(attempts.stream().allMatch(event -> event.getLong("endNanos")
                    >= event.getLong("startNanos")));
            assertTrue(Files.readString(root.resolve("failures.jfr.metadata.json"))
                    .contains("\"exportTruncated\":false"));
        } finally {
            restore(previous);
        }
    }

    @Test
    void rawRecordingSurvivesExportFailure(@TempDir Path root) throws Exception {
        String previous = System.getProperty("hyperraft.diagnostics");
        System.setProperty("hyperraft.diagnostics", "true");
        Path file = root.resolve("retained.jfr");
        try {
            var recording = BenchmarkRecording.start(file);
            try (var span = DiagnosticSpan.start("TEST", "n", "g", 1, 1)) {
                assertTrue(DiagnosticSpan.enabled());
            }
            Files.createDirectory(root.resolve("retained.jfr.jsonl"));
            assertThrows(java.io.IOException.class, recording::close);
            assertTrue(Files.size(file) > 0);
            assertTrue(RecordingFile.readAllEvents(file).stream().anyMatch(event ->
                    event.getEventType().getName().equals("io.hyperraft.DiagnosticSpan")));
            recording.close();
        } finally {
            restore(previous);
        }
    }

    @Test
    void realAeronRequestsCorrelateToDurableApplyWithoutChangingPayload(@TempDir Path root)
            throws Exception {
        String previous = System.getProperty("hyperraft.diagnostics");
        System.setProperty("hyperraft.diagnostics", "true");
        Path file = root.resolve("requests.jfr");
        try (var cluster = new BenchmarkCluster(root.resolve("cluster"), 3, 1, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(30));
            var group = cluster.groups().getFirst();
            var command = new CounterCodec().command(32);
            byte[] original = new CounterCodec().encode(command);
            try (var client = cluster.writeClient(8)) {
                client.execute(group, command).toCompletableFuture().get(30, TimeUnit.SECONDS);
                try (var recording = BenchmarkRecording.start(file);
                     var workers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
                    var pending = new java.util.ArrayList<CompletableFuture<?>>();
                    for (int worker = 0; worker < 8; worker++) {
                        pending.add(CompletableFuture.runAsync(() -> {
                            for (int request = 0; request < 8; request++) {
                                client.execute(group, command).toCompletableFuture().join();
                            }
                        }, workers));
                    }
                    CompletableFuture.allOf(pending.toArray(CompletableFuture[]::new))
                            .get(60, TimeUnit.SECONDS);
                }
            }
            cluster.verify(java.util.Map.of(group, 65L), Duration.ofSeconds(10));
            assertArrayEquals(original, new CounterCodec().encode(command));
            List<RecordedEvent> events = RecordingFile.readAllEvents(file);
            assertFalse(events.stream().anyMatch(event -> List.of(
                    "jdk.InitialEnvironmentVariable", "jdk.InitialSystemProperty", "jdk.SystemProcess")
                    .contains(event.getEventType().getName())));
            var spans = events.stream().filter(event -> event.getEventType().getName()
                    .equals("io.hyperraft.DiagnosticSpan")).toList();
            var attempts = spans.stream().filter(event -> event.getString("stage")
                    .equals("CLIENT_EXECUTE")).toList();
            assertEquals(64, attempts.size());
            for (var attempt : attempts) {
                long id = attempt.getLong("requestId");
                assertTrue(id > 0);
                var responses = spans.stream().filter(event -> event.getString("stage")
                        .equals("SERVER_RESPONSE") && event.getLong("requestId") == id).toList();
                assertEquals(1, responses.size());
                var response = responses.getFirst();
                long index = response.getLong("firstIndex");
                assertTrue(index > 0);
                assertTrue(events.stream().filter(event -> event.getEventType().getName()
                        .equals("io.hyperraft.WriteStage")).anyMatch(event ->
                        event.getString("stage").equals("APPLIED")
                                && event.getString("node").equals(response.getString("node"))
                                && event.getLong("firstIndex") <= index
                                && event.getLong("lastIndex") >= index));
            }
            for (String stage : List.of("FORCE_DATA", "FORCE_METADATA", "APPLY_READ",
                    "APPLY_EXECUTE", "REQUEST_ENCODE", "CLIENT_RESPONSE")) {
                assertTrue(spans.stream().anyMatch(event -> event.getString("stage").equals(stage)), stage);
            }
            // Retain a fixed-operation fixture for the offline correlation gate.
            // This has no timed TPS sample and is never Benchmark acceptance evidence.
            Path output = Path.of("build", "diagnostic-test");
            Files.createDirectories(output.resolve("raw"));
            for (String suffix : List.of("", ".jsonl", ".metadata.json")) {
                Files.copy(root.resolve("requests.jfr" + suffix),
                        output.resolve("requests.jfr" + suffix),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(output.resolve("raw/requests.json"),
                    "{\"testOnly\":true,\"succeeded\":64,\"failed\":0,"
                            + "\"backpressured\":0,\"valid\":true}");

        } finally {
            restore(previous);
        }
    }

    private static void restore(String previous) {
        if (previous == null) {
            System.clearProperty("hyperraft.diagnostics");
        } else {
            System.setProperty("hyperraft.diagnostics", previous);
        }
    }
}
