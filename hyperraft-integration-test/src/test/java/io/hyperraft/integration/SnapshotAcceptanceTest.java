package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Snapshot capture, recovery, real Aeron install, and Group isolation acceptance. */
class SnapshotAcceptanceTest {
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Test
    void sameGroupReplicasCaptureDifferentIndexesAndRecoverTheirOwnCheckpoint(@TempDir Path root)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            int follower = cluster.followers().getFirst();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));
            var earlier = cluster.captureSnapshot(follower);
            cluster.write(2);
            cluster.awaitConverged(3, List.of(1L, 2L));
            var later = cluster.captureSnapshot(leader);
            assertTrue(later.snapshot().lastIncludedIndex() > earlier.snapshot().lastIncludedIndex());
            assertEquals(earlier.membership(), later.membership());
            assertTrue(earlier.membership().isVoter(cluster.nodeView(follower).nodeId()));
            var storedFollower = new FileSnapshotStorage(root.resolve("storage"),
                    cluster.nodeView(follower).nodeId(), RaftClusterHarness.GROUP);
            var storedLeader = new FileSnapshotStorage(root.resolve("storage"),
                    cluster.nodeView(leader).nodeId(), RaftClusterHarness.GROUP);
            assertEquals(earlier, storedFollower.latest().orElseThrow());
            assertEquals(later, storedLeader.latest().orElseThrow());
            cluster.restartNode(follower);
            assertEquals(3, cluster.counter(follower).observedValue());
            assertEquals(List.of(1L, 2L), cluster.counter(follower).appliedAmounts());
            assertTrue(cluster.applyView(follower).appliedIndex() <= cluster.nodeView(follower).commitIndex());
            cluster.write(3);
            cluster.awaitConverged(6, List.of(1L, 2L, 3L));
        }
    }

    @Test
    void localSnapshotCompactsAndRestartReplaysOnlyCommittedTail(@TempDir Path root)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.write(2);
            cluster.write(3);
            cluster.awaitConverged(6, List.of(1L, 2L, 3L));
            var snapshot = cluster.captureSnapshot(leader);
            long boundary = snapshot.snapshot().lastIncludedIndex();
            assertEquals(cluster.applyView(leader).appliedIndex(), boundary);
            assertTrue(boundary <= cluster.nodeView(leader).commitIndex());
            assertEquals(cluster.nodeView(leader).currentTerm(),
                    snapshot.snapshot().lastIncludedTerm());
            FileLogStorage log = new FileLogStorage(root.resolve("storage"),
                    cluster.nodeView(leader).nodeId(), RaftClusterHarness.GROUP);
            assertEquals(boundary, log.boundaryIndex());
            assertEquals(snapshot.snapshot().lastIncludedTerm(), log.term(boundary));
            assertTrue(log.entry(boundary).isEmpty());

            cluster.write(4);
            cluster.write(5);
            cluster.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
            cluster.restartNode(leader);
            assertEquals(15, cluster.counter(leader).observedValue());
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L),
                    cluster.counter(leader).appliedAmounts());
            cluster.awaitConverged(15, List.of(1L, 2L, 3L, 4L, 5L));
        }
    }

    @Test
    void farBehindFollowerInstallsChunkedSnapshotAndResumesReplication(@TempDir Path root)
            throws Exception {
        try (FaultNetwork network = new FaultNetwork();
                RaftClusterHarness cluster = new RaftClusterHarness(root, 3, 100_000, network)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            int lagging = cluster.followers().getFirst();
            cluster.writeLocally(leader, 1);
            cluster.awaitConverged(1, List.of(1L));
            for (int peer = 0; peer < 3; peer++) {
                if (peer != lagging) {
                    network.partition(RaftClusterHarness.GROUP,
                            cluster.nodeView(peer).nodeId(),
                            cluster.nodeView(lagging).nodeId());
                }
            }
            cluster.stopNode(lagging);
            List<Long> amounts = new ArrayList<>();
            amounts.add(1L);
            for (long amount = 2; amount <= 20; amount++) {
                cluster.writeLocally(leader, amount);
                amounts.add(amount);
            }
            var snapshot = cluster.captureSnapshot(leader);
            assertTrue(snapshot.payloadLength() > 3 * 32 * 1024);
            long boundary = snapshot.snapshot().lastIncludedIndex();
            for (long amount = 21; amount <= 25; amount++) {
                cluster.writeLocally(leader, amount);
                amounts.add(amount);
            }

            cluster.startNode(lagging);
            network.heal();
            try {
                cluster.awaitConverged(325, amounts);
            } catch (AssertionError failure) {
                throw new AssertionError("Snapshot catch-up views: "
                        + cluster.nodeView(0) + " / " + cluster.nodeView(1) + " / "
                        + cluster.nodeView(2) + "; apply: "
                        + cluster.applyView(0) + " / " + cluster.applyView(1) + " / "
                        + cluster.applyView(2) + "; business: "
                        + cluster.counter(0).observedValue() + " / "
                        + cluster.counter(1).observedValue() + " / "
                        + cluster.counter(2).observedValue(), failure);
            }
            FileLogStorage recovered = new FileLogStorage(root.resolve("storage"),
                    cluster.nodeView(lagging).nodeId(), RaftClusterHarness.GROUP);
            assertTrue(recovered.boundaryIndex() >= boundary);
            assertEquals(325, cluster.counter(lagging).observedValue());
            assertTrue(recovered.lastIndex() > recovered.boundaryIndex());
        }
    }

    @Test
    void failedCaptureKeepsLogAndReplicaAvailable(@TempDir Path root) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));
            cluster.counter(leader).failNextSnapshot();
            assertThrows(ExecutionException.class, () -> cluster.captureSnapshot(leader));
            FileLogStorage log = new FileLogStorage(root.resolve("storage"),
                    cluster.nodeView(leader).nodeId(), RaftClusterHarness.GROUP);
            assertEquals(0, log.boundaryIndex());
            assertTrue(log.entry(1).isPresent());
            cluster.write(2);
            cluster.awaitConverged(3, List.of(1L, 2L));
            assertEquals(3, cluster.counter(leader).observedValue());
            assertTrue(cluster.captureSnapshot(leader).snapshot().lastIncludedIndex() >= 2);
        }
    }

    @Test
    void corruptedSnapshotPreventsProtocolStartup(@TempDir Path root) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));
            var descriptor = cluster.captureSnapshot(leader);
            NodeId node = cluster.nodeView(leader).nodeId();
            cluster.stopNode(leader);
            Path payload = ReplicaStorageDirectory.at(root.resolve("storage"), node,
                    RaftClusterHarness.GROUP).path().resolve("snapshots")
                    .resolve("snap-" + descriptor.snapshot().lastIncludedIndex() + "-"
                            + descriptor.snapshot().snapshotId().value())
                    .resolve("payload.bin");
            byte[] bytes = Files.readAllBytes(payload);
            bytes[0] ^= 0x7f;
            Files.write(payload, bytes);

            RecoveryFailure failure = assertThrows(RecoveryFailure.class,
                    () -> cluster.startNode(leader));
            assertEquals(RecoveryFailure.Reason.SNAPSHOT_CORRUPTION, failure.reason());
        }
    }

    @Test
    void independentGroupsCaptureAndRecoverWithoutCrossContamination(@TempDir Path root)
            throws Exception {
        List<GroupId> groups = List.of(new GroupId("a"), new GroupId("b"));
        Map<GroupId, CounterStateMachine> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = ClusterHarness.typed(root, 1, election(), groups,
                (node, group) -> {
                    CounterStateMachine machine = new CounterStateMachine();
                    counters.put(group, machine);
                    return machine;
                }, new DefaultCommandCodec(), TypedWriteSettings.defaults())) {
            for (GroupId group : groups) {
                FileLogStorage log = new FileLogStorage(root.resolve("storage"), cluster.id(0), group);
                log.append(new io.hyperraft.core.log.LogEntry(1, 1,
                        new DefaultCommandCodec().encode(new CounterStateMachine.Add(
                                group.value().equals("a") ? 10 : 20))));
                log.commit(1);
                new io.hyperraft.storage.election.FileElectionMetadataStorage(
                        root.resolve("storage"), cluster.id(0), group)
                        .save(new io.hyperraft.storage.election.ElectionMetadata(1, null));
            }
            cluster.start(0);
            var first = cluster.server(0).captureSnapshot(groups.getFirst())
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertEquals(1, first.snapshot().lastIncludedIndex());
            assertEquals(10, counters.get(groups.getFirst()).observedValue());
            assertEquals(20, counters.get(groups.getLast()).observedValue());
            assertTrue(new FileSnapshotStorage(root.resolve("storage"), cluster.id(0),
                    groups.getLast()).latest().isEmpty());
            cluster.stop(0);
            cluster.start(0);
            assertEquals(10, counters.get(groups.getFirst()).observedValue());
            assertEquals(20, counters.get(groups.getLast()).observedValue());
        }
    }

    @Test
    void threeGroupsCaptureWriteAndInstallIndependently(@TempDir Path root)
            throws Exception {
        for (int repetition = 1; repetition <= 5; repetition++) {
            verifyThreeGroupSnapshot(Files.createDirectory(root.resolve("repetition-" + repetition)));
        }
    }

    /**
     * Exercises one fresh three-Group snapshot scenario with a committed setup.
     */
    private void verifyThreeGroupSnapshot(Path root) throws Exception {
        GroupId a = new GroupId("snapshot-a");
        GroupId b = new GroupId("snapshot-b");
        GroupId c = new GroupId("snapshot-c");
        Map<String, CounterStateMachine> counters = new ConcurrentHashMap<>();
        try (FaultNetwork network = new FaultNetwork();
                ClusterHarness cluster = ClusterHarness.typedWithTransport(root, 3, election(),
                List.of(a, b, c), (node, group) -> {
                    CounterStateMachine machine = new CounterStateMachine(100_000);
                    counters.put(node.value() + ":" + group.value(), machine);
                    return machine;
                }, (node, aeron) -> new FaultTransportConfig(node, aeron, network))) {
            for (int index = 0; index < 3; index++) {
                network.register(cluster.id(index), cluster.endpoint(index));
            }
            cluster.startAll();
            for (GroupId group : List.of(a, b, c)) {
                awaitLeader(cluster, group);
            }
            write(cluster, a, awaitLeader(cluster, a), 10);
            write(cluster, b, awaitLeader(cluster, b), 20);
            write(cluster, c, awaitLeader(cluster, c), 1);
            cluster.await(() -> allCounters(cluster, counters, c, 1,
                    List.of(1L)), WAIT);

            int cLeader = awaitLeader(cluster, c);
            int lagging = (cLeader + 1) % 3;
            int otherVoter = 3 - cLeader - lagging;
            network.partition(c, cluster.id(lagging), cluster.id(cLeader));
            network.partition(c, cluster.id(lagging), cluster.id(otherVoter));
            cluster.stop(lagging);
            for (long amount = 2; amount <= 5; amount++) {
                write(cluster, c, cLeader, amount);
            }
            cluster.await(() -> counters.get(cluster.id(otherVoter).value() + ":" + c.value())
                    .observedValue() == 15, WAIT);
            cluster.server(cLeader).captureSnapshot(c).get(WAIT.toSeconds(), TimeUnit.SECONDS);
            cluster.server(otherVoter).captureSnapshot(c).get(WAIT.toSeconds(), TimeUnit.SECONDS);
            cluster.start(lagging);
            network.heal();
            cluster.await(() -> cluster.leaderIndex(a) >= 0
                    && cluster.leaderIndex(b) >= 0, WAIT);
            int aLeader = awaitLeader(cluster, a);
            CompletableFuture<?> aCapture = cluster.server(aLeader).captureSnapshot(a);
            write(cluster, b, awaitLeader(cluster, b), 3);
            aCapture.get(WAIT.toSeconds(), TimeUnit.SECONDS);

            try {
                cluster.await(() -> allCounters(cluster, counters, a, 10, List.of(10L))
                        && allCounters(cluster, counters, b, 23, List.of(20L, 3L))
                        && allCounters(cluster, counters, c, 15,
                                List.of(1L, 2L, 3L, 4L, 5L)), WAIT);
            } catch (AssertionError failure) {
                throw new AssertionError("Snapshot convergence; groups=" + List.of(a, b, c).stream()
                        .map(group -> group + "=" + cluster.activeViews(group)).toList()
                        + "; business=" + counters.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + entry.getValue().observedValue()
                                + "/" + entry.getValue().appliedAmounts()).toList(), failure);
            }
            assertTrue(new FileSnapshotStorage(root.resolve("storage"),
                    cluster.id(lagging), c).latest().isPresent(), () ->
                    "Group C catch-up: leader=" + cluster.leaderIndex(c)
                            + ", lagging=" + lagging + ", views="
                            + cluster.activeViews(c) + ", boundaries="
                            + new FileLogStorage(root.resolve("storage"), cluster.id(0), c)
                                    .boundaryIndex() + "/"
                            + new FileLogStorage(root.resolve("storage"), cluster.id(1), c)
                                    .boundaryIndex() + "/"
                            + new FileLogStorage(root.resolve("storage"), cluster.id(2), c)
                                    .boundaryIndex());
            assertTrue(new FileSnapshotStorage(root.resolve("storage"),
                    cluster.id(lagging), b).latest().isEmpty());
        }
    }

    /**
     * Captures an initialized Leader after all live fixture replicas agree on its epoch.
     *
     * <p>Observing the LEADER role alone can precede its current-term NO_OP commit
     * and leave startup elections in flight. Setup writes require the committed
     * current-term prefix, while the fault scenario still controls later failures.
     * No accepted request is retried and the existing wait bound is unchanged.
     */
    private static int awaitLeader(ClusterHarness cluster, GroupId group) {
        int[] observed = {-1};
        cluster.await(() -> {
            int leader = cluster.leaderIndex(group);
            if (leader < 0) {
                return false;
            }
            var view = cluster.server(leader).view(group);
            var peers = cluster.activeViews(group);
            boolean ready = view.lastLogIndex() > 0
                    && view.lastLogTerm() == view.currentTerm()
                    && view.commitIndex() == view.lastLogIndex()
                    && peers.size() == cluster.size()
                    && peers.stream().allMatch(peer -> peer.currentTerm() == view.currentTerm()
                            && view.nodeId().equals(peer.leaderId())
                            && peer.commitIndex() >= view.commitIndex());
            if (ready) {
                observed[0] = leader;
            }
            return ready;
        }, WAIT);
        return observed[0];
    }

    /**
     * Waits for the specific business command's committed Apply result.
     *
     * <p>A local durable append and an applied-index threshold cannot identify a
     * command after a leadership change can replace an uncommitted log position.
     * The snapshot fixture therefore uses the real client success boundary, with
     * retries disabled and a reply listener outside the ephemeral sender range.
     */
    private static void write(ClusterHarness cluster, GroupId group,
                              int leader, long amount) throws Exception {
        var topology = cluster.discovery().registry();
        var providers = topology.nodes().keySet().stream().collect(
                java.util.stream.Collectors.toMap(node -> node, node -> "aeron"));
        var rpcTopology = new Registry(topology.clusterNodes(), topology.nodes(), providers);
        try (var endpoints = new ReservedEndpoints()) {
            NodeId lease = new NodeId("snapshot-client-reply");
            Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(lease));
            endpoints.release(lease);
            try (var client = HyperRaftClient.builder()
                    .clusterId(ClusterHarness.CLUSTER)
                    .discovery(() -> rpcTopology)
                    .transport(new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                    .bootstrapNodes(List.of(cluster.id(leader)))
                    .replyEndpoint(reply)
                    .writeRetryPolicy(WriteRetryPolicy.NONE)
                    .build()) {
                client.execute(group, new CounterStateMachine.Add(amount), WAIT)
                        .toCompletableFuture().get(WAIT.toSeconds(), TimeUnit.SECONDS);
            }
        }
    }

    private static boolean allCounters(ClusterHarness cluster,
                                       Map<String, CounterStateMachine> counters,
                                       GroupId group, long value, List<Long> amounts) {
        for (int index = 0; index < 3; index++) {
            CounterStateMachine counter = counters.get(
                    cluster.id(index).value() + ":" + group.value());
            if (counter == null || counter.observedValue() != value
                    || !counter.appliedAmounts().equals(amounts)) {
                return false;
            }
        }
        return true;
    }

    private static ElectionConfig election() {
        return new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600),
                Duration.ofMillis(70));
    }
}
