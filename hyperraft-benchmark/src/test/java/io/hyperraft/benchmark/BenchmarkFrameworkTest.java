package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class BenchmarkFrameworkTest {
    @Test void clusterStartsAndStops(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(15));
            assertEquals(3, cluster.servers().size());
            assertEquals(1, cluster.leadership().size());
        }
    }

    @Test void tenGroupClusterElects(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 10, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(90));
            assertEquals(10, cluster.leadership().size());
        }
    }

    @Test void hundredGroupClusterElects(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 100, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(180));
            assertEquals(100, cluster.leadership().size());
        }
    }

    @Test void hundredGroupShortWritesRemainIsolated(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 100, 2)) {
            BenchmarkScenario scenario = new BenchmarkScenario("hundred-groups-smoke",
                    3, 100, 32, 4, 8, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    Duration.ZERO, Duration.ofSeconds(3), 1);
            BenchmarkResult result = new BenchmarkRunner(Duration.ofSeconds(20))
                    .run(cluster, scenario, 1);
            assertTrue(result.valid(), result.invalidReason());
            assertEquals(100, result.groupSuccesses().size());
        }
    }

    @Test void shortRealAeronBenchmarkProducesNonEmptyResult(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            BenchmarkResult result = new BenchmarkRunner(Duration.ofSeconds(10)).run(cluster,
                    scenario(1, 0), 1);
            assertTrue(result.valid(), result.invalidReason());
            assertTrue(result.succeeded() > 0);
            assertEquals(result.succeeded(), result.groupSuccesses().get("group-1"));
        }
    }

    @Test void openLoopSamplesWhileProducerRuns(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            BenchmarkScenario open = new BenchmarkScenario("open-sampling", 3, 1,
                    32, 2, 8, BenchmarkScenario.Mode.OPEN, 4, 0, 2,
                    Duration.ZERO, Duration.ofSeconds(2), 1);
            BenchmarkResult result = new BenchmarkRunner(Duration.ofSeconds(10))
                    .run(cluster, open, 1);
            assertTrue(result.valid(), result.invalidReason());
            assertEquals(3, result.windows().size());
            assertTrue(result.windows().stream().allMatch(
                    window -> window.heapStartBytes() > 0));
            assertTrue(result.maxThreadCount() > 0);
            assertTrue(result.maxScheduleLagNanos() >= 0);
        }
    }

    @Test void saturationClassifiesBackpressureAndTimeout(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            BenchmarkScenario overloaded = new BenchmarkScenario("saturation-probe", 3, 1,
                    32, 8, 512, BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                    Duration.ofSeconds(2), Duration.ofSeconds(5), 1);
            BenchmarkResult result = new BenchmarkRunner(Duration.ofSeconds(10))
                    .run(cluster, overloaded, 1);
            assertTrue(result.backpressured() > 0, result.toString());
            // A saturated accepted write may exceed the Client deadline. It remains
            // ambiguous, while failures other than backpressure/ambiguity are bugs.
            assertEquals(result.failed(), result.unknownOutcomes(), result.toString());
            assertEquals(0, result.otherFailures(), result.toString());
        }
    }

    @Test void histogramRecordsEverySuccess() {
        LatencyHistogram histogram = new LatencyHistogram();
        for (int i = 1; i <= 1000; i++) histogram.record(i * 1000L);
        assertEquals(1000, histogram.count());
        assertTrue(histogram.percentile(99) >= histogram.percentile(95));
        assertEquals(1_000_000, histogram.maxNanos());
    }

    @Test void reportContainsEnvironmentMetadata(@TempDir Path temporary) throws Exception {
        BenchmarkReporter reporter = new BenchmarkReporter(temporary, "test");
        String environment = Files.readString(reporter.directory().resolve("environment.json"));
        assertTrue(environment.contains("gitCommit"));
        assertTrue(environment.contains("jdkVersion"));
        assertTrue(environment.contains("storageSyncMode"));
        assertTrue(environment.contains("environmentFingerprint"));
    }

    @Test void multiGroupWorkloadDistributesAcrossConfiguredGroups() {
        List<GroupId> groups = List.of(new GroupId("a"), new GroupId("b"),
                new GroupId("c"));
        Set<GroupId> selected = new HashSet<>();
        for (int i = 0; i < 30; i++) {
            selected.add(BenchmarkRunner.chooseGroup(i, scenario(3, 0), groups));
        }
        assertEquals(Set.copyOf(groups), selected);
    }

    @Test void payloadSizesAreEncodedExactly() {
        CounterCodec codec = new CounterCodec();
        for (int size : new int[] {32, 128, 512, 1024, 4096, 16384}) {
            byte[] encoded = codec.encode(codec.command(size));
            assertEquals(size, encoded.length);
            assertEquals(1, ((BenchmarkCluster.IncrementCommand)
                    codec.decode(encoded)).delta());
        }
    }

    @Test void backpressureIsAccountedSeparately() {
        GroupId group = new GroupId("g");
        BenchmarkRunner.Phase phase = new BenchmarkRunner.Phase(List.of(group));
        BenchmarkRunner.complete(phase, group, System.nanoTime(),
                new WriteFailure(WriteStatus.BACKPRESSURE), true);
        assertEquals(1, phase.backpressured.sum());
        assertEquals(0, phase.success.sum());
        assertEquals(0, phase.failed.sum());
    }

    @Test void failedWriteIsExcludedFromSuccessfulThroughput() {
        GroupId group = new GroupId("g");
        BenchmarkRunner.Phase phase = new BenchmarkRunner.Phase(List.of(group));
        BenchmarkRunner.complete(phase, group, System.nanoTime(),
                new WriteFailure(WriteStatus.UNKNOWN_OUTCOME), true);
        assertEquals(1, phase.failed.sum());
        assertEquals(1, phase.unknownOutcomes.sum());
        assertEquals(0, phase.otherFailures.sum());
        assertEquals(1, phase.ambiguousByGroup.get(group).sum());
        assertEquals(0, phase.success.sum());
        assertEquals(0, phase.latency.count());
    }

    @Test void ambiguousOutcomeRequiresReplicaAgreementAndBound(@TempDir Path temporary)
            throws Exception {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(15));
            GroupId group = cluster.groups().getFirst();
            try (var client = cluster.client(8)) {
                client.execute(group, new CounterCodec().command(32))
                        .toCompletableFuture().get(30, java.util.concurrent.TimeUnit.SECONDS);
            }
            var one = new java.util.concurrent.atomic.LongAdder();
            one.increment();
            cluster.verifyAmbiguous(Map.of(group, 0L), Map.of(group, one),
                    Duration.ofSeconds(5));
            assertThrows(IllegalStateException.class, () -> cluster.verifyAmbiguous(
                    Map.of(group, 0L), Map.of(group,
                            new java.util.concurrent.atomic.LongAdder()),
                    Duration.ofMillis(50)));
        }
    }

    @Test void stateCorrectnessCheckRejectsWrongCounter(@TempDir Path temporary) {
        try (BenchmarkCluster cluster = new BenchmarkCluster(temporary.resolve("cluster"),
                3, 1, 2)) {
            cluster.awaitLeaders(Duration.ofSeconds(15));
            assertThrows(IllegalStateException.class, () -> cluster.verify(
                    Map.of(cluster.groups().getFirst(), 1L), Duration.ofMillis(50)));
            cluster.verify(Map.of(cluster.groups().getFirst(), 0L), Duration.ofSeconds(1));
        }
    }

    @Test void leaderTermChangeInvalidatesIteration() {
        GroupId group = new GroupId("g");
        assertTrue(BenchmarkRunner.leadershipChanged(Map.of(group, "node-1:1"),
                Map.of(group, "node-2:2")));
        assertFalse(BenchmarkRunner.leadershipChanged(Map.of(group, "node-1:1"),
                Map.of(group, "node-1:1")));
    }

    private static BenchmarkScenario scenario(int groups, int hot) {
        return new BenchmarkScenario("framework", 3, groups, 32, 1, 1,
                BenchmarkScenario.Mode.CLOSED, 0, hot, 2,
                Duration.ZERO, Duration.ofSeconds(1), 1);
    }
}
