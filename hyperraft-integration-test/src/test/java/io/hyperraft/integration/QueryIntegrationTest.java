package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.QueryFailure;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class QueryIntegrationTest {
    private static final GroupId GROUP = new GroupId("query-group");
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Test
    void realAeronReadPathsAndLeaderNoOp(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= 1, WAIT);
            assertEquals(
                    LogEntryKind.NO_OP,
                    cluster.server(leader).replica(GROUP).entry(1).orElseThrow().kind());
            assertEquals(0, machines.get(cluster.id(leader)).applyCount.get());

            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(10))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                assertEquals(
                        10L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(
                        10L,
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(1, machines.get(cluster.id(leader)).applyCount.get());
            }

            int follower = (leader + 1) % cluster.size();
            cluster.await(
                    () ->
                            cluster.server(follower).applyView(GROUP).appliedIndex()
                                    >= cluster.server(leader).applyView(GROUP).appliedIndex(),
                    WAIT);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(follower)))) {
                assertEquals(
                        10L,
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(
                        10L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(cluster.id(leader), client.cachedLeader(GROUP));
            }
        }
    }

    @Test
    void noQuorumNeverDowngradesLinearizableButLocalStillReads(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(7))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                for (int i = 0; i < cluster.size(); i++) {
                    if (i != leader) cluster.stop(i);
                }
                assertFailure(
                        client.query(
                                        GROUP,
                                        new Get(),
                                        ReadConsistency.LINEARIZABLE,
                                        Duration.ofMillis(500))
                                .toCompletableFuture(),
                        QueryStatus.TIMEOUT);
                assertEquals(
                        7L,
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                cluster.await(() -> cluster.server(leader).pendingReads(GROUP) == 0, WAIT);
            }
        }
    }

    @Test
    void localReadReturnsAppliedStateWhileLocalLogHasUncommittedSuffix(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(7))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                for (int index = 0; index < cluster.size(); index++) {
                    if (index != leader) {
                        cluster.stop(index);
                    }
                }
                long committed = cluster.server(leader).view(GROUP).commitIndex();
                cluster.server(leader)
                        .append(GROUP, new DefaultCommandCodec().encode(new Increment(3)))
                        .get(5, TimeUnit.SECONDS);
                assertEquals(committed, cluster.server(leader).view(GROUP).commitIndex());
                assertEquals(
                        7L,
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void readWaitsForAppliedBarrierAndQueryDoesNotRaceApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() >= 1, WAIT);
            Counter machine = machines.get(cluster.id(leader));
            machine.blockNextApply();
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<?> write =
                        client.execute(GROUP, new Increment(9)).toCompletableFuture();
                assertTrue(machine.applyEntered.await(20, TimeUnit.SECONDS));
                try {
                    cluster.await(
                            () -> cluster.server(leader).view(GROUP).commitIndex() >= 2, WAIT);
                    CompletableFuture<Long> read =
                            client.query(GROUP, new Get()).toCompletableFuture();
                    cluster.await(
                            () ->
                                    cluster.server(leader).queryProcesses(GROUP).stream()
                                            .anyMatch(
                                                    process ->
                                                            process.stage()
                                                                    .equals("WAITING_APPLY")),
                            WAIT);
                    assertFalse(read.isDone());
                    assertEquals(0, machine.queryCount.get());
                    machine.releaseApply();
                    write.get(20, TimeUnit.SECONDS);
                    assertEquals(9L, read.get(20, TimeUnit.SECONDS));
                } finally {
                    machine.releaseApply();
                }
            }
        }
    }

    @Test
    void hundredConcurrentQueriesComplete(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        ReadSettings reads =
                new ReadSettings(
                        128,
                        Duration.ofMillis(500),
                        256,
                        Duration.ofSeconds(5),
                        Duration.ofMillis(100));
        try (ClusterHarness cluster = cluster(temporary, machines, reads)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                List<CompletableFuture<Long>> queries = new ArrayList<>();
                for (int i = 0; i < 100; i++) {
                    queries.add(client.query(GROUP, new Get()).toCompletableFuture());
                }
                for (CompletableFuture<Long> query : queries) {
                    assertEquals(0L, query.get(20, TimeUnit.SECONDS));
                }
            }
        }
    }

    @Test
    void timedOutSlowQueryIsInterruptedAndDoesNotBlockLaterApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        ReadSettings reads =
                new ReadSettings(
                        64,
                        Duration.ofNanos(250_000),
                        1,
                        Duration.ofMillis(200),
                        Duration.ofMillis(20));
        try (ClusterHarness cluster = cluster(temporary, machines, reads)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            Counter machine = machines.get(cluster.id(leader));
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> slow =
                        client.query(
                                        GROUP,
                                        new Slow(),
                                        ReadConsistency.LOCAL,
                                        Duration.ofSeconds(2))
                                .toCompletableFuture();
                assertTrue(machine.slowEntered.await(20, TimeUnit.SECONDS));
                assertEquals(1, cluster.server(leader).queryProcesses(GROUP).size());
                assertFailure(
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL).toCompletableFuture(),
                        QueryStatus.BACKPRESSURE);
                assertFailure(slow, QueryStatus.TIMEOUT);
                assertTrue(machine.slowInterrupted.await(20, TimeUnit.SECONDS));
                cluster.await(() -> cluster.server(leader).queryProcesses(GROUP).isEmpty(), WAIT);
                client.execute(GROUP, new Increment(3))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                assertEquals(
                        3L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void lostQueryResponseCanBeRetriedWithoutMutation(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (LostResponseClient client = new LostResponseClient(
                    cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(4), Duration.ofSeconds(5))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                int applies = machines.get(cluster.id(leader)).applyCount.get();
                client.dropNextQueryResponse();
                assertFailure(
                        client.query(
                                        GROUP,
                                        new Get(),
                                        ReadConsistency.LOCAL,
                                        Duration.ofMillis(300))
                                .toCompletableFuture(),
                        QueryStatus.TIMEOUT);
                assertEquals(
                        4L,
                        client.query(GROUP, new Get(), ReadConsistency.LINEARIZABLE,
                                        Duration.ofSeconds(5))
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(applies, machines.get(cluster.id(leader)).applyCount.get());
            }
        }
    }

    @Test
    void newLeaderCommitsItsNoOpBeforeServingRead(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int oldLeader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(oldLeader)))) {
                client.execute(GROUP, new Increment(10))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                client.execute(GROUP, new Increment(20))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
            }
            cluster.await(
                    () -> machines.values().stream().allMatch(machine -> machine.value == 30),
                    WAIT);
            cluster.stop(oldLeader);
            cluster.await(
                    () ->
                            cluster.leaderIndex(GROUP) >= 0
                                    && cluster.leaderIndex(GROUP) != oldLeader,
                    WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                assertEquals(
                        30L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                long index = cluster.server(leader).view(GROUP).commitIndex();
                assertEquals(
                        LogEntryKind.NO_OP,
                        cluster.server(leader).replica(GROUP).entry(index).orElseThrow().kind());
                assertEquals(
                        cluster.server(leader).view(GROUP).currentTerm(),
                        cluster.server(leader).replica(GROUP).entry(index).orElseThrow().term());
                assertEquals(2, machines.get(cluster.id(leader)).applyCount.get());
            }
        }
    }

    @Test
    void readsAndStateRemainGroupLocal(@TempDir Path temporary) throws Exception {
        GroupId other = new GroupId("other-query-group");
        Map<String, Counter> machines = new ConcurrentHashMap<>();
        ElectionConfig election =
                new ElectionConfig(
                        Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofMillis(150));
        try (ClusterHarness cluster =
                ClusterHarness.typedWithReads(
                        temporary,
                        3,
                        election,
                        List.of(GROUP, other),
                        (nodeId, groupId) -> {
                            Counter machine = new Counter();
                            machines.put(nodeId.value() + "/" + groupId.value(), machine);
                            return machine;
                        },
                        new DefaultCommandCodec(),
                        new DefaultQueryCodec(),
                        TypedWriteSettings.defaults(),
                        ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(
                    () -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(other) >= 0, WAIT);
            cluster.await(
                    () ->
                            cluster.activeViews(GROUP).size() == 3
                                    && cluster.activeViews(other).size() == 3
                                    && cluster.activeViews(GROUP).stream()
                                            .allMatch(view -> view.commitIndex() >= 1)
                                    && cluster.activeViews(other).stream()
                                            .allMatch(view -> view.commitIndex() >= 1),
                    WAIT);
            int leaderA = cluster.leaderIndex(GROUP);
            int leaderB = cluster.leaderIndex(other);
            try (HyperRaftClient client =
                    client(cluster, List.of(cluster.id(0), cluster.id(1), cluster.id(2)))) {
                client.execute(GROUP, new Increment(10), Duration.ofSeconds(20))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                client.execute(other, new Increment(3), Duration.ofSeconds(20))
                        .toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                assertEquals(
                        10L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(
                        3L,
                        client.query(other, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void timedOutCallbackRemainsVisibleUntilItActuallyExits(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        ReadSettings reads =
                new ReadSettings(
                        64,
                        Duration.ofNanos(250_000),
                        1,
                        Duration.ofMillis(200),
                        Duration.ofMillis(20));
        try (ClusterHarness cluster = cluster(temporary, machines, reads)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            Counter machine = machines.get(cluster.id(leader));
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> stuck =
                        client.query(
                                        GROUP,
                                        new Stubborn(),
                                        ReadConsistency.LOCAL,
                                        Duration.ofSeconds(2))
                                .toCompletableFuture();
                assertTrue(machine.stubbornEntered.await(20, TimeUnit.SECONDS));
                try {
                    assertFailure(stuck, QueryStatus.TIMEOUT);
                    cluster.await(
                            () ->
                                    cluster.server(leader).queryProcesses(GROUP).stream()
                                            .anyMatch(
                                                    process ->
                                                            process.stage()
                                                                    .equals("INTERRUPT_REQUESTED")),
                            WAIT);
                    assertFailure(
                            client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                    .toCompletableFuture(),
                            QueryStatus.BACKPRESSURE);
                } finally {
                    machine.stubbornRelease.countDown();
                }
                cluster.await(() -> cluster.server(leader).queryProcesses(GROUP).isEmpty(), WAIT);
                assertEquals(
                        0L,
                        client.query(GROUP, new Get(), ReadConsistency.LOCAL)
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    void customQueryCodecRunsOnceAtEachClientServerBoundary(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        CountingQueryCodec codec = new CountingQueryCodec();
        ElectionConfig election =
                new ElectionConfig(
                        Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
        try (ClusterHarness cluster =
                ClusterHarness.typedWithReads(
                        temporary,
                        3,
                        election,
                        List.of(GROUP),
                        (nodeId, groupId) -> {
                            Counter machine = new Counter();
                            machines.put(nodeId, machine);
                            return machine;
                        },
                        new DefaultCommandCodec(),
                        codec,
                        TypedWriteSettings.defaults(),
                        ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client =
                    HyperRaftClient.builder()
                            .clusterId(ClusterHarness.CLUSTER)
                            .discovery(cluster.discovery())
                            .transport(
                                    new AeronTransportConfig(
                                            cluster.aeronDirectory(), 2001, 2048, 2000, false))
                            .bootstrapNodes(List.of(cluster.id(leader)))
                            .queryCodec(codec)
                            .build()) {
                assertEquals(
                        0L,
                        client.query(GROUP, new Get())
                                .toCompletableFuture()
                                .get(20, TimeUnit.SECONDS));
                assertEquals(1, codec.encodedQueries.get());
                assertEquals(1, codec.decodedQueries.get());
                assertEquals(1, codec.encodedResults.get());
                assertEquals(1, codec.decodedResults.get());
            }
        }
    }

    @Test
    void largeQueryAndResultFailWithoutTruncation(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                ExecutionException rejected =
                        assertThrows(
                                ExecutionException.class,
                                () ->
                                        client.query(GROUP, new LargeQuery(new byte[33 * 1024]))
                                                .toCompletableFuture()
                                                .get(20, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, rejected.getCause());
                assertEquals(0, machines.get(cluster.id(leader)).queryCount.get());
                assertFailure(
                        client.query(GROUP, new LargeResult()).toCompletableFuture(),
                        QueryStatus.RESULT_ENCODE_FAILED);
            }
        }
    }

    @Test
    void shutdownFailsPendingReadWithoutRunningQuery(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, machines, ReadSettings.defaults())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            for (int node = 0; node < cluster.size(); node++) {
                if (node != leader) cluster.stop(node);
            }
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> pending =
                        client.query(
                                        GROUP,
                                        new Get(),
                                        ReadConsistency.LINEARIZABLE,
                                        Duration.ofSeconds(5))
                                .toCompletableFuture();
                cluster.await(() -> cluster.server(leader).pendingReads(GROUP) == 1, WAIT);
                cluster.stop(leader);
                ExecutionException failure =
                        assertThrows(
                                ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
                assertEquals(
                        QueryStatus.SERVER_STOPPED,
                        assertInstanceOf(QueryFailure.class, failure.getCause()).status());
                assertEquals(0, machines.get(cluster.id(leader)).queryCount.get());
            }
        }
    }

    private static void assertFailure(CompletableFuture<?> future, QueryStatus status)
            throws Exception {
        ExecutionException failure =
                assertThrows(ExecutionException.class, () -> future.get(20, TimeUnit.SECONDS));
        assertEquals(status, assertInstanceOf(QueryFailure.class, failure.getCause()).status());
    }

    private static ClusterHarness cluster(
            Path temporary, Map<NodeId, Counter> machines, ReadSettings reads) {
        ElectionConfig election =
                new ElectionConfig(
                        Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
        return ClusterHarness.typedWithReads(
                temporary,
                3,
                election,
                List.of(GROUP),
                (nodeId, groupId) -> {
                    Counter counter = new Counter();
                    machines.put(nodeId, counter);
                    return counter;
                },
                new DefaultCommandCodec(),
                new DefaultQueryCodec(),
                TypedWriteSettings.defaults(),
                reads);
    }

    private static HyperRaftClient client(ClusterHarness cluster, List<NodeId> bootstrap) {
        return HyperRaftClient.builder()
                .clusterId(ClusterHarness.CLUSTER)
                .discovery(cluster.discovery())
                .transport(
                        new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                .bootstrapNodes(bootstrap)
                .build();
    }

    private record Increment(long delta) implements Command<Long> {}

    private record Get() implements Query<Long> {}

    private record Slow() implements Query<Long> {}

    private record Stubborn() implements Query<Long> {}

    private record LargeQuery(byte[] payload) implements Query<Long> {}

    private record LargeResult() implements Query<byte[]> {}

    private static final class CountingQueryCodec implements QueryCodec {
        private final DefaultQueryCodec delegate = new DefaultQueryCodec();
        private final AtomicInteger encodedQueries = new AtomicInteger();
        private final AtomicInteger decodedQueries = new AtomicInteger();
        private final AtomicInteger encodedResults = new AtomicInteger();
        private final AtomicInteger decodedResults = new AtomicInteger();

        @Override
        public byte[] encodeQuery(Query<?> query) {
            encodedQueries.incrementAndGet();
            return delegate.encodeQuery(query);
        }

        @Override
        public Query<?> decodeQuery(byte[] payload) {
            decodedQueries.incrementAndGet();
            return delegate.decodeQuery(payload);
        }

        @Override
        public byte[] encodeResult(Query<?> query, Object result) {
            encodedResults.incrementAndGet();
            return delegate.encodeResult(query, result);
        }

        @Override
        public <R> R decodeResult(Query<R> query, byte[] payload) {
            decodedResults.incrementAndGet();
            return delegate.decodeResult(query, payload);
        }
    }

    private static final class Counter implements StateMachine {
        private volatile long value;
        private final AtomicInteger applyCount = new AtomicInteger();
        private final AtomicInteger queryCount = new AtomicInteger();
        private volatile CountDownLatch applyEntered = new CountDownLatch(0);
        private volatile CountDownLatch applyRelease = new CountDownLatch(0);
        private final CountDownLatch slowEntered = new CountDownLatch(1);
        private final CountDownLatch slowInterrupted = new CountDownLatch(1);
        private final CountDownLatch stubbornEntered = new CountDownLatch(1);
        private final CountDownLatch stubbornRelease = new CountDownLatch(1);

        private void blockNextApply() {
            applyEntered = new CountDownLatch(1);
            applyRelease = new CountDownLatch(1);
        }

        private void releaseApply() {
            applyRelease.countDown();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            CountDownLatch release = applyRelease;
            if (release.getCount() > 0) {
                applyEntered.countDown();
                try {
                    release.await();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            }
            value += ((Increment) command).delta();
            applyCount.incrementAndGet();

            return (R) Long.valueOf(value);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R query(Query<R> query) {
            queryCount.incrementAndGet();
            if (query instanceof Get) return (R) Long.valueOf(value);
            if (query instanceof Slow) {
                slowEntered.countDown();
                try {
                    Thread.sleep(10_000);
                } catch (InterruptedException failure) {
                    slowInterrupted.countDown();
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
                return (R) Long.valueOf(value);
            }
            if (query instanceof Stubborn) {
                stubbornEntered.countDown();
                while (stubbornRelease.getCount() > 0) {
                    try {
                        stubbornRelease.await();
                    } catch (InterruptedException ignored) {
                        // Exercise an application callback that ignores cooperative interruption.
                    }
                }
                return (R) Long.valueOf(value);
            }
            if (query instanceof LargeResult) return (R) new byte[33 * 1024];
            throw new IllegalArgumentException("unsupported Query");
        }
    }
}
