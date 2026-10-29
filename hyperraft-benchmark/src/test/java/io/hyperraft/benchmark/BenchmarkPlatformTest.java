package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies persisted case contracts, raw histogram evidence and owned resources.
 */
final class BenchmarkPlatformTest {
    private static final String CASE = """
            name=platform-case
            nodes=3
            groups=1
            payloadBytes=32
            clients=4
            inflight=8
            mode=CLOSED
            targetTps=0
            hotPercent=0
            stripes=2
            warmupSeconds=10
            measureSeconds=20
            iterations=3
            iteration=2
            """;

    @Test
    void persistedCasePreservesThePlannedRepetition(@TempDir Path root) throws Exception {
        Path path = root.resolve("case.properties");
        Files.writeString(path, CASE);
        BenchmarkCase parsed = BenchmarkCase.read(path);
        assertEquals(2, parsed.iteration());
        assertEquals(3, parsed.scenario().iterations());
        assertEquals("platform-case", parsed.scenario().name());
        assertEquals(Duration.ofSeconds(20), parsed.scenario().measure());
        assertEquals(BenchmarkScenario.Mode.CLOSED, parsed.scenario().mode());
    }

    @Test
    void persistedCaseRejectsUnknownMissingAndInvalidFields(@TempDir Path root) throws Exception {
        Path path = root.resolve("case.properties");
        for (String invalid : new String[] {
                CASE + "sync=false\n",
                CASE.replace("iteration=2\n", ""),
                CASE.replace("iteration=2", "iteration=4"),
                CASE.replace("targetTps=0", "targetTps=1"),
                CASE.replace("name=platform-case", "name=../escape"),
                CASE.replace("groups=1", "groups=501"),
                CASE.replace("clients=4", "clients=65"),
                CASE.replace("inflight=8", "inflight=513"),
                CASE.replace("measureSeconds=20", "measureSeconds=7201"),
                CASE.replace("mode=CLOSED", "mode=OPEN")
                        .replace("targetTps=0", "targetTps=1000000")
                        .replace("measureSeconds=20", "measureSeconds=7200")}) {
            Files.writeString(path, invalid);
            assertThrows(IllegalArgumentException.class, () -> BenchmarkCase.read(path));
        }
    }

    @Test
    void persistedCaseSupportsFiveHundredGroupsWithoutStartingServers(@TempDir Path root) throws Exception {
        Path path = root.resolve("case.properties");
        Files.writeString(path, CASE.replace("groups=1", "groups=500"));
        assertEquals(500, BenchmarkCase.read(path).scenario().groups());
    }

    @Test
    void scheduleIncludesEveryIntendedSendBeforeTheDeadline() {
        assertEquals(0, BenchmarkRunner.scheduledRequests(Duration.ZERO, 7));
        assertEquals(1, BenchmarkRunner.scheduledRequests(Duration.ofNanos(1), 7));
        assertEquals(4, BenchmarkRunner.scheduledRequests(Duration.ofMillis(501), 7));
        assertEquals(140, BenchmarkRunner.scheduledRequests(Duration.ofSeconds(20), 7));
    }

    @Test
    void histogramRetainsSmallValuesAndImmutableRawCounts() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int value = 1; value < 128; value++) {
            histogram.record(value);
        }
        var captured = histogram.snapshot();
        assertEquals(127, captured.size());
        for (int position = 0; position < captured.size(); position++) {
            assertEquals(position + 1, captured.get(position).lowerBoundNanos());
            assertEquals(1, captured.get(position).count());
        }
        assertEquals(127, histogram.percentile(100));
        assertThrows(UnsupportedOperationException.class, captured::clear);
        histogram.record(Long.MAX_VALUE);
        assertEquals(127, captured.stream().mapToLong(LatencyHistogram.Bucket::count).sum());
        assertEquals(128, histogram.snapshot().stream().mapToLong(LatencyHistogram.Bucket::count).sum());
        assertEquals(Long.MAX_VALUE, histogram.maxNanos());
        assertTrue(histogram.snapshot().getLast().lowerBoundNanos() > 0);
    }

    @Test
    void executorClosesAcceptedWorkAndRejectsAfterShutdown() throws Exception {
        var handle = BenchmarkExecutors.create("platform-test", 1, 1);
        try {
            assertEquals(7, handle.executor().submit(() -> 7).get(5, TimeUnit.SECONDS));
        } finally {
            handle.close();
        }
        assertTrue(handle.executor().isTerminated());
        assertThrows(RejectedExecutionException.class, () -> handle.executor().execute(() -> {}));
    }

    @Test
    void reportersUseTheMeasuredDataRootAndUniqueOutput(@TempDir Path root) throws Exception {
        Path data = root.resolve("data");
        var first = new BenchmarkReporter(root.resolve("reports"), "case", data);
        var second = new BenchmarkReporter(root.resolve("reports"), "case", data);
        assertNotEquals(first.directory(), second.directory());
        assertEquals(data.toAbsolutePath(), first.dataDirectory());
        String environment = Files.readString(first.directory().resolve("environment.json"));
        assertTrue(environment.contains(data.toAbsolutePath().toString()));
        assertTrue(environment.contains("same-jvm-loopback-udp"));
        assertFalse(environment.contains("whole-image"));
    }
}
