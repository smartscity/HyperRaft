package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Fixed-operation native TCP tests for Group isolation, durable replay and cleanup.
 *
 * <p>No timed workload or performance threshold is used by these acceptance cases.
 */
@Timeout(120)
final class JraftMultiGroupTest {
    @ParameterizedTest
    @CsvSource({"3,3", "5,2"})
    void sharedListenersRouteDistinctCountersAndReplicas(int nodes, int groups, @TempDir Path root)
            throws Exception {
        Path data = root.resolve("cluster");
        try (var cluster = new JraftBenchmarkCluster(data, scenario(nodes, groups))) {
            cluster.awaitLeaders(Duration.ofSeconds(30));
            assertEquals(groups, cluster.leadership().size());
            assertEquals(nodes, cluster.nodes().size());
            Map<GroupId, Long> expected = new LinkedHashMap<>();
            try (var client = cluster.writeClient(8)) {
                for (int index = 0; index < groups; index++) {
                    GroupId group = cluster.groups().get(index);
                    for (long count = 1; count <= index + 1; count++) {
                        assertEquals(count, client.execute(group, new CounterCodec().command(32))
                                .toCompletableFuture().get(20, TimeUnit.SECONDS));
                    }
                    expected.put(group, (long) index + 1);
                }
                assertEquals(0, client.inflightCount());
                assertTrue(client.execute(new GroupId("missing"), new CounterCodec().command(32))
                        .toCompletableFuture().isCompletedExceptionally());
            }
            cluster.verify(expected, Duration.ofSeconds(10));
            assertThrows(IllegalArgumentException.class,
                    () -> cluster.verify(Map.of(cluster.groups().getFirst(), 1L), Duration.ofSeconds(1)));
            for (int node = 1; node <= nodes; node++) {
                for (GroupId group : cluster.groups()) {
                    assertTrue(Files.isDirectory(data.resolve("node-" + node).resolve(group.value()).resolve("log")));
                }
            }
        }
        assertFalse(Files.exists(data));
    }

    @Test
    void failedPartialStartupJoinsAlreadyStartedGroups(@TempDir Path root) throws Exception {
        Path data = root.resolve("cluster");
        Files.createDirectories(data.resolve("node-1"));
        Files.writeString(data.resolve("node-1/group-2"), "blocks the second Group directory");
        var before = java.util.Set.copyOf(com.alipay.sofa.jraft.NodeManager.getInstance().getAllNodes());
        var failure = assertThrows(IllegalStateException.class,
                () -> new JraftBenchmarkCluster(data, scenario(3, 2)));
        assertEquals("JRaft cluster startup failed", failure.getMessage());
        assertInstanceOf(java.io.UncheckedIOException.class, failure.getCause());
        assertEquals(before, java.util.Set.copyOf(com.alipay.sofa.jraft.NodeManager.getInstance().getAllNodes()));
        assertEquals(0, failure.getSuppressed().length);
        assertEquals(0, failure.getCause().getSuppressed().length);
        assertFalse(Files.exists(data), "all native services joined before iteration cleanup");
    }

    @Test
    void stoppedGroupKeepsOtherGroupListenerAndRejoinsFromItsOwnFiles(@TempDir Path root) throws Exception {
        try (var cluster = new JraftBenchmarkCluster(root.resolve("cluster"), scenario(3, 2))) {
            cluster.awaitLeaders(Duration.ofSeconds(30));
            GroupId a = cluster.groups().get(0);
            GroupId b = cluster.groups().get(1);
            try (var client = cluster.writeClient(4)) {
                assertEquals(1L, client.execute(a, new CounterCodec().command(32))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(1L, client.execute(b, new CounterCodec().command(32))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cluster.verify(Map.of(a, 1L, b, 1L), Duration.ofSeconds(10));
                int node = cluster.leader(b);
                String stable = cluster.leadership().get(b);
                cluster.stopReplica(a, node);
                assertNotNull(cluster.observe().failure(), "steady-state observation must flag missing replicas");
                assertThrows(IllegalStateException.class, cluster::leadership);
                assertEquals(2L, client.execute(b, new CounterCodec().command(32))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cluster.startReplica(a, node);
                cluster.awaitLeaders(Duration.ofSeconds(30));
                cluster.verify(Map.of(a, 1L, b, 2L), Duration.ofSeconds(15));
                assertEquals(stable, cluster.leadership().get(b));
            }
            int oldLeader = cluster.leader(a);
            cluster.stopReplica(a, oldLeader);
            cluster.awaitLeaders(Duration.ofSeconds(30));
            assertNotEquals(oldLeader, cluster.leader(a));
            try (var client = cluster.writeClient(4)) {
                assertEquals(2L, client.execute(a, new CounterCodec().command(32))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(3L, client.execute(b, new CounterCodec().command(32))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }
            cluster.startReplica(a, oldLeader);
            cluster.verify(Map.of(a, 2L, b, 3L), Duration.ofSeconds(15));
        }
    }

    private static BenchmarkScenario scenario(int nodes, int groups) {
        return new BenchmarkScenario("correctness", nodes, groups, 32, 4, 8,
                BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                Duration.ZERO, Duration.ofSeconds(1), 1);
    }
}
