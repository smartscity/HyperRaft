package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteFailure;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.rpc.WriteStatus;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.agrona.concurrent.UnsafeBuffer;

final class TypedWriteIntegrationTest {
    private static final GroupId GROUP = new GroupId("typed-group");
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Test
    void basicTypedWriteUsesRealAeronAndAppliesOnEveryReplica(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
            int leader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                Long result = client.execute(GROUP, new Increment(10))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS);
                assertEquals(10L, result);
                assertEquals(2, cluster.server(leader).applyView(GROUP).appliedIndex());
                assertTrue(cluster.server(leader).view(GROUP).currentTerm() > 0);
                cluster.await(() -> counters.values().stream()
                        .allMatch(counter -> counter.value() == 10), WAIT);
                assertEquals(3, counters.size());
            }
        }
    }

    @Test
    void standaloneClientEmbeddedMediaDriverWritesAcrossUdp(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = HyperRaftClient.builder()
                    .clusterId(ClusterHarness.CLUSTER)
                    .discovery(cluster.discovery())
                    .transport(new AeronTransportConfig(
                            temporary.resolve("client-aeron").toString(),
                            2001, 2048, 2000, true))
                    .bootstrapNodes(List.of(cluster.id(leader)))
                    .build()) {
                client.execute(GROUP, new Increment(6)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == 6), WAIT);
            }
        }
    }

    @Test
    void multipleWritesProduceSameStateOnThreeReplicas(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                assertEquals(10L, client.execute(GROUP, new Increment(10))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(30L, client.execute(GROUP, new Increment(20))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(25L, client.execute(GROUP, new Increment(-5))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == 25), WAIT);
            }
        }
    }

    @Test
    void responseWaitsForLeaderStateMachineApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> write = client.execute(GROUP,
                        new Increment(10)).toCompletableFuture();
                assertTrue(machine.awaitEntered());
                try {
                    cluster.await(() -> cluster.server(leader).view(GROUP).commitIndex() == 2,
                            WAIT);
                    assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
                    assertFalse(write.isDone());
                } finally {
                    machine.release();
                }
                assertEquals(10L, write.get(20, TimeUnit.SECONDS));
                cluster.await(() -> cluster.server(leader).applyView(GROUP)
                        .appliedIndex() == 2, WAIT);
            }
        }
    }

    @Test
    void noQuorumWriteTimesOutUnknownWithoutCommitOrApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            for (int node = 0; node < 3; node++) {
                if (node != leader) cluster.stop(node);
            }
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> write = client.execute(GROUP,
                        new Increment(10), Duration.ofSeconds(2)).toCompletableFuture();
                cluster.await(() -> cluster.server(leader).view(GROUP).lastLogIndex() == 2,
                        WAIT);
                assertFailure(write, WriteStatus.UNKNOWN_OUTCOME);
                assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
                assertEquals(1, cluster.server(leader).view(GROUP).commitIndex());
                assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
                assertEquals(0, counters.get(cluster.id(leader)).value());
            }
        }
    }

    @Test
    void followerReturnsLeaderHintAndClientRetriesOnlyOnce(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            int follower = (leader + 1) % 3;
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(follower)))) {
                assertEquals(10L, client.execute(GROUP, new Increment(10))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(cluster.id(leader), client.cachedLeader(GROUP));
                assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
            }
        }
    }

    @Test
    void unknownLeaderUsesBootstrapNodesAndCachesWinner(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(0), cluster.id(1), cluster.id(2)))) {
                assertEquals(null, client.cachedLeader(GROUP));
                assertEquals(10L, client.execute(GROUP, new Increment(10))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(cluster.id(leader), client.cachedLeader(GROUP));
            }
        }
    }

    @Test
    void bootstrapSkipsNodeThatDoesNotHostRequestedGroup(@TempDir Path temporary)
            throws Exception {
        GroupId a = new GroupId("group-a");
        GroupId b = new GroupId("group-b");
        Map<NodeGroup, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = ClusterHarness.typed(temporary, 3, election(),
                List.of(a, b), (nodeId, groupId) -> {
                    Counter machine = new Counter();
                    machines.put(new NodeGroup(nodeId, groupId), machine);
                    return machine;
                }, new DefaultCommandCodec(), TypedWriteSettings.defaults(),
                (nodeId, groupId) -> !nodeId.equals(new NodeId("node-1"))
                        || groupId.equals(a))) {
            cluster.startAll();
            int leaderB = leader(cluster, b);
            assertFalse(cluster.server(0).replicas().containsKey(b));
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(0), cluster.id(1), cluster.id(2)))) {
                assertEquals(7L, client.execute(b, new Increment(7))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
                assertEquals(cluster.id(leaderB), client.cachedLeader(b));
                cluster.await(() -> machines.get(new NodeGroup(cluster.id(1), b))
                        .value() == 7 && machines.get(new NodeGroup(cluster.id(2), b))
                        .value() == 7, WAIT);
            }
        }
    }

    @Test
    void newLeaderAcceptsWriteAfterOldLeaderStops(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int oldLeader = leader(cluster);
            try (HyperRaftClient first = client(cluster, List.of(cluster.id(oldLeader)))) {
                first.execute(GROUP, new Increment(10)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
            }
            cluster.await(() -> counters.size() == 3 && counters.values().stream()
                    .allMatch(counter -> counter.value() == 10), WAIT);
            cluster.stop(oldLeader);
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0
                    && cluster.leaderIndex(GROUP) != oldLeader, WAIT);
            int nextLeader = cluster.leaderIndex(GROUP);
            try (HyperRaftClient second = client(cluster, List.of(cluster.id(nextLeader)))) {
                assertEquals(30L, second.execute(GROUP, new Increment(20))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS));
            }
            for (int node = 0; node < 3; node++) {
                if (node != oldLeader) {
                    int survivor = node;
                    cluster.await(() -> counters.get(cluster.id(survivor)).value() == 30, WAIT);
                }
            }
        }
    }

    @Test
    void leaderStepDownWhileWritePendingReturnsUnknownWithoutResend(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> write = client.execute(GROUP,
                        new Increment(10)).toCompletableFuture();
                assertTrue(machine.awaitEntered());
                try {
                    long oldTerm = cluster.server(leader).view(GROUP).currentTerm();
                    long entryTerm = cluster.server(leader).replica(GROUP).entry(2)
                            .orElseThrow().term();
                    NodeId newLeader = cluster.id((leader + 1) % 3);
                    Replication higherTerm = new Replication(oldTerm + 1, newLeader,
                            2, entryTerm, 2, List.of());
                    sendPeer(cluster, leader, new PeerMessage(MessageType.REPLICATION,
                            77_001, ClusterHarness.CLUSTER, GROUP, newLeader,
                            RaftPeerCodec.encode(higherTerm)));
                    cluster.await(() -> cluster.server(leader).view(GROUP).currentTerm()
                            > oldTerm && cluster.server(leader).view(GROUP).role()
                            == ReplicaRole.FOLLOWER, WAIT);
                    assertFailure(write, WriteStatus.UNKNOWN_OUTCOME);
                } finally {
                    machine.release();
                }
            }
        }
    }

    @Test
    void lostSuccessResponseIsUnknownAndDoesNotResend(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (LostResponseClient client = new LostResponseClient(
                    cluster, List.of(cluster.id(leader)))) {
                client.dropNextWriteResponse();
                CompletableFuture<Long> write = client.execute(GROUP,
                        new Increment(10), Duration.ofSeconds(3)).toCompletableFuture();
                cluster.await(() -> counters.get(cluster.id(leader)).value() == 10, WAIT);
                assertFailure(write, WriteStatus.UNKNOWN_OUTCOME);
                assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
            }
        }
    }

    @Test
    void explicitNotLeaderRetryNeverDuplicatesLogEntry(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            int follower = (leader + 2) % 3;
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(follower)))) {
                client.execute(GROUP, new Increment(7)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == 7), WAIT);
            }
        }
    }

    @Test
    void unsentRequestRetriesAnotherBootstrapEndpoint(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            int down = (leader + 1) % 3;
            cluster.stop(down);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(down), cluster.id(leader)))) {
                Long result = client.execute(GROUP, new Increment(10),
                                Duration.ofSeconds(10))
                        .toCompletableFuture().get(20, TimeUnit.SECONDS);
                assertEquals(10L, result);
                assertEquals(2, cluster.server(leader).applyView(GROUP).appliedIndex());
            }
        }
    }

    @Test
    void closingClientAfterSendProducesUnknownOutcomeWithoutRetry(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            HyperRaftClient client = client(cluster, List.of(cluster.id(leader)));
            CompletableFuture<Long> write = client.execute(GROUP,
                    new Increment(10)).toCompletableFuture();
            assertTrue(machine.awaitEntered());
            try {
                cluster.await(() -> cluster.server(leader).pendingWrites(GROUP) == 1, WAIT);
                client.close();
                assertFailure(write, WriteStatus.UNKNOWN_OUTCOME);
            } finally {
                machine.release();
                client.close();
            }
            cluster.await(() -> counters.get(cluster.id(leader)).value() == 10, WAIT);
        }
    }

    @Test
    void stateMachineFailureReturnsApplyFailedAfterCommit(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                assertFailure(client.execute(GROUP, new Fail()).toCompletableFuture(),
                        WriteStatus.APPLY_FAILED);
                cluster.await(() -> cluster.server(leader).applyView(GROUP).status()
                        == io.hyperraft.runtime.state.ApplyStatus.APPLY_FAILED, WAIT);
                assertEquals(2, cluster.server(leader).view(GROUP).commitIndex());
                assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
                assertEquals(2, cluster.server(leader).applyView(GROUP).failedIndex());
            }
        }
    }

    @Test
    void failedGroupRejectsLaterWriteBeforeAppend(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                assertFailure(client.execute(GROUP, new Fail()).toCompletableFuture(),
                        WriteStatus.APPLY_FAILED);
                assertFailure(client.execute(GROUP, new Increment(10)).toCompletableFuture(),
                        WriteStatus.APPLY_FAILED);
                assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
            }
        }
    }

    @Test
    void applyFailureInOneGroupDoesNotStopAnotherGroup(@TempDir Path temporary)
            throws Exception {
        GroupId a = new GroupId("group-a");
        GroupId b = new GroupId("group-b");
        Map<NodeGroup, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = multiGroupCluster(temporary, List.of(a, b),
                machines, TypedWriteSettings.defaults(), new DefaultCommandCodec())) {
            cluster.startAll();
            int leaderA = leader(cluster, a);
            int leaderB = leader(cluster, b);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leaderA), cluster.id(leaderB)))) {
                assertFailure(client.execute(a, new Fail()).toCompletableFuture(),
                        WriteStatus.APPLY_FAILED);
                client.execute(b, new Increment(10)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> machines.get(new NodeGroup(cluster.id(leaderB), b))
                        .value() == 10, WAIT);
                assertTrue(cluster.server(leaderB).applyView(b).appliedIndex() >= 2);
                assertEquals(io.hyperraft.runtime.state.ApplyStatus.APPLY_FAILED,
                        cluster.server(leaderA).applyView(a).status());
            }
        }
    }

    @Test
    void clientWritesStayIsolatedAcrossTwoGroups(@TempDir Path temporary)
            throws Exception {
        GroupId a = new GroupId("group-a");
        GroupId b = new GroupId("group-b");
        Map<NodeGroup, Counter> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = multiGroupCluster(temporary, List.of(a, b),
                machines, TypedWriteSettings.defaults(), new DefaultCommandCodec())) {
            cluster.startAll();
            int leaderA = leader(cluster, a);
            int leaderB = leader(cluster, b);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leaderA), cluster.id(leaderB)))) {
                client.execute(a, new Increment(10)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                client.execute(b, new Increment(100)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                client.execute(a, new Increment(20)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                client.execute(b, new Increment(-30)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> machines.size() == 6 && machines.entrySet().stream()
                        .allMatch(item -> item.getValue().value()
                                == (item.getKey().groupId.equals(a) ? 30 : 70)), WAIT);
                for (int node = 0; node < 3; node++) {
                    assertTrue(cluster.server(node).applyView(a).appliedIndex() >= 3);
                    assertTrue(cluster.server(node).applyView(b).appliedIndex() >= 3);
                }
            }
        }
    }

    @Test
    void concurrentClientsGetUniqueIndicesAndOrderedApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        DefaultCommandCodec codec = new DefaultCommandCodec();
        try (ClusterHarness cluster = ClusterHarness.typed(temporary, 3,
                election(), List.of(GROUP), (nodeId, groupId) -> {
                    Counter counter = new Counter();
                    counters.put(nodeId, counter);
                    return counter;
                }, codec, TypedWriteSettings.defaults())) {
            cluster.startAll();
            int leader = leader(cluster);
            List<HyperRaftClient> clients = new ArrayList<>();
            try {
                for (int index = 0; index < 3; index++) {
                    clients.add(client(cluster, List.of(cluster.id(leader))));
                }
                List<CompletableFuture<Long>> writes = new ArrayList<>();
                long sum = 0;
                for (int index = 1; index <= 30; index++) {
                    sum += index;
                    writes.add(clients.get(index % 3).execute(GROUP, new Increment(index))
                            .toCompletableFuture());
                }
                Set<Long> indices = new HashSet<>();
                for (CompletableFuture<Long> write : writes) {
                    indices.add(write.get(30, TimeUnit.SECONDS));
                }
                assertEquals(30, indices.size());
                long expected = sum;
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == expected), WAIT);
                Counter leaderCounter = counters.get(cluster.id(leader));
                List<Command<?>> applied = leaderCounter.applied();
                assertEquals(30, applied.size());
                for (int index = 1; index <= 30; index++) {
                    Command<?> inLog = codec.decode(cluster.server(leader).replica(GROUP)
                            .entry(index + 1).orElseThrow().payload());
                    assertEquals(inLog, applied.get(index - 1));
                }
            } finally {
                clients.forEach(HyperRaftClient::close);
            }
        }
    }

    @Test
    void serverPendingWriteLimitReturnsBackpressure(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        TypedWriteSettings settings = new TypedWriteSettings(2, 64,
                1, Duration.ofSeconds(30));
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters,
                settings, new DefaultCommandCodec())) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> first = client.execute(GROUP,
                        new Increment(1)).toCompletableFuture();
                assertTrue(machine.awaitEntered());
                try {
                    assertFailure(client.execute(GROUP, new Increment(2))
                            .toCompletableFuture(), WriteStatus.BACKPRESSURE);
                    assertEquals(1, cluster.server(leader).pendingWrites(GROUP));
                    assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
                } finally {
                    machine.release();
                }
                first.get(20, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void clientInflightLimitReturnsBackpressure(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leader)), 1)) {
                CompletableFuture<Long> first = client.execute(GROUP,
                        new Increment(1)).toCompletableFuture();
                assertTrue(machine.awaitEntered());
                try {
                    assertFailure(client.execute(GROUP, new Increment(2))
                            .toCompletableFuture(), WriteStatus.BACKPRESSURE);
                    assertEquals(1, client.inflightCount());
                } finally {
                    machine.release();
                }
                first.get(20, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void invalidHugeTimeoutDoesNotConsumeClientInflightCredit(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leader)), 1)) {
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> client.execute(GROUP, new Increment(1),
                                        Duration.ofSeconds(Long.MAX_VALUE))
                                .toCompletableFuture().get(5, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, failure.getCause());
                assertEquals(0, client.inflightCount());
                client.execute(GROUP, new Increment(2)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void defaultCodecWorksWithoutApplicationCodecConfiguration(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters,
                TypedWriteSettings.defaults(), null)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(11)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == 11), WAIT);
            }
        }
    }

    @Test
    void defaultCodecSupportsPrimitiveStringBytesAndEnumOverNetwork(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        AllFields value = new AllFields(true, (byte) -3, (short) 17, 1234,
                8_765_432_109L, 1.25f, -9.5d, "Raft-业务",
                new byte[] {0, 1, -1, 0}, Choice.SECOND);
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, value).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.applied().size() == 1), WAIT);
                for (Counter machine : counters.values()) {
                    AllFields decoded = assertInstanceOf(AllFields.class,
                            machine.applied().get(0));
                    assertEquals(value.enabled(), decoded.enabled());
                    assertEquals(value.tiny(), decoded.tiny());
                    assertEquals(value.small(), decoded.small());
                    assertEquals(value.number(), decoded.number());
                    assertEquals(value.large(), decoded.large());
                    assertEquals(value.ratio(), decoded.ratio());
                    assertEquals(value.measure(), decoded.measure());
                    assertEquals(value.text(), decoded.text());
                    assertArrayEquals(value.bytes(), decoded.bytes());
                    assertEquals(value.choice(), decoded.choice());
                }
            }
        }
    }

    @Test
    void unsupportedDefaultCodecShapeFailsBeforeAnyNetworkSend(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> client.execute(GROUP, new Unsupported())
                                .toCompletableFuture().get(5, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, failure.getCause());
                assertEquals(1, cluster.server(leader).view(GROUP).lastLogIndex());
            }
        }
    }

    @Test
    void customCodecReplacesDefaultCodecForClientAndApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        CountingCodec codec = new CountingCodec();
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters,
                TypedWriteSettings.defaults(), codec)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leader)), 256, codec)) {
                client.execute(GROUP, new Increment(12)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.value() == 12), WAIT);
                assertEquals(1, codec.encodes.get());
                assertEquals(3, codec.decodes.get());
            }
        }
    }

    @Test
    void commandIsEncodedOnceAndDecodedOnlyAtEachReplicaApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        CountingCodec codec = new CountingCodec();
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters,
                TypedWriteSettings.defaults(), codec)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster,
                    List.of(cluster.id(leader)), 256, codec)) {
                client.execute(GROUP, new Increment(27)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> codec.decodes.get() == 3, WAIT);
                assertEquals(1, codec.encodes.get());
                for (int node = 0; node < 3; node++) {
                    assertArrayEquals(CountingCodec.bytes(27),
                            cluster.server(node).replica(GROUP).entry(2)
                                    .orElseThrow().payload());
                    assertEquals(1, codec.decodesFor(cluster.id(node)));
                }
            }
        }
    }

    @Test
    void hotGroupYieldsStripeToOtherGroupAfterBoundedDrain(@TempDir Path temporary)
            throws Exception {
        GroupId a = new GroupId("group-a");
        GroupId b = new GroupId("group-b");
        Map<NodeGroup, Counter> machines = new ConcurrentHashMap<>();
        DefaultCommandCodec codec = new DefaultCommandCodec();
        TypedWriteSettings settings = new TypedWriteSettings(1, 16,
                256, Duration.ofSeconds(30));
        try (ClusterHarness cluster = multiGroupCluster(temporary, List.of(a, b),
                machines, settings, codec)) {
            cluster.startAll();
            int leaderA = leader(cluster, a);
            int leaderB = leader(cluster, b);
            Counter blockedA = machines.get(new NodeGroup(cluster.id(0), a));
            AtomicLong aWhenBApplied = new AtomicLong(-1);
            machines.get(new NodeGroup(cluster.id(0), b)).onApply(() ->
                    aWhenBApplied.set(cluster.server(0).applyView(a).appliedIndex()));
            blockedA.blockNext();
            long lastAIndex = cluster.server(leaderA)
                    .append(a, codec.encode(new Increment(1)))
                    .get(5, TimeUnit.SECONDS).index();
            assertTrue(blockedA.awaitEntered());
            try {
                byte[] payload = codec.encode(new Increment(1));
                for (int index = 2; index <= 1000; index++) {
                    lastAIndex = cluster.server(leaderA).append(a, payload)
                            .get(5, TimeUnit.SECONDS).index();
                }
                long finalAIndex = lastAIndex;
                cluster.await(() -> cluster.server(0).view(a).commitIndex() >= finalAIndex,
                        Duration.ofSeconds(120));
                try (HyperRaftClient client = client(cluster,
                        List.of(cluster.id(leaderB)))) {
                    CompletableFuture<Long> writeB = client.execute(b,
                            new Increment(1)).toCompletableFuture();
                    cluster.await(() -> cluster.server(0).view(b).commitIndex() == 2,
                            WAIT);
                    cluster.await(() -> cluster.server(0).applyView(b).pendingApply(),
                            WAIT);
                    blockedA.release();
                    writeB.get(20, TimeUnit.SECONDS);
                }
            } finally {
                blockedA.release();
            }
            cluster.await(() -> machines.get(new NodeGroup(cluster.id(0), b))
                    .value() == 1, WAIT);
            assertTrue(aWhenBApplied.get() >= 1 && aWhenBApplied.get() < lastAIndex);
            long finalAIndex = lastAIndex;
            cluster.await(() -> cluster.server(0).applyView(a).appliedIndex() >= finalAIndex,
                    Duration.ofSeconds(120));
            assertEquals(1000, blockedA.applied().size());
        }
    }

    @Test
    void sharedStripeSaturationReturnsBackpressureAndOtherGroupRecovers(
            @TempDir Path temporary) throws Exception {
        GroupId a = new GroupId("saturated-group-a");
        GroupId b = new GroupId("saturated-group-b");
        Map<NodeGroup, Counter> machines = new ConcurrentHashMap<>();
        TypedWriteSettings settings = new TypedWriteSettings(
                1, 16, 1, Duration.ofSeconds(30));
        try (ClusterHarness cluster = ClusterHarness.typed(
                temporary, 1, election(), List.of(a, b), (nodeId, groupId) -> {
                    Counter counter = new Counter();
                    machines.put(new NodeGroup(nodeId, groupId), counter);
                    return counter;
                }, new DefaultCommandCodec(), settings)) {
            cluster.startAll();
            int leaderA = leader(cluster, a);
            int leaderB = leader(cluster, b);
            Counter blocked = machines.get(new NodeGroup(cluster.id(leaderA), a));
            blocked.blockNext();
            try (HyperRaftClient clientA = client(cluster, List.of(cluster.id(leaderA)));
                    HyperRaftClient clientB = client(cluster, List.of(cluster.id(leaderB)))) {
                CompletableFuture<Long> first = clientA.execute(a,
                        new Increment(1)).toCompletableFuture();
                assertTrue(blocked.awaitEntered());
                try {
                    assertFailure(clientA.execute(a, new Increment(2))
                            .toCompletableFuture(), WriteStatus.BACKPRESSURE);
                    assertEquals(1, cluster.server(leaderA).pendingWrites(a));
                    CompletableFuture<Long> other = clientB.execute(b,
                            new Increment(5)).toCompletableFuture();
                    cluster.await(() -> cluster.server(leaderB).pendingWrites(b) == 1,
                            WAIT);
                    assertFalse(other.isDone());
                    assertTrue(cluster.server(leaderB).pendingWrites(b) <= 1);
                    blocked.release();
                    first.get(20, TimeUnit.SECONDS);
                    other.get(20, TimeUnit.SECONDS);
                } finally {
                    blocked.release();
                }
                cluster.await(() -> machines.get(new NodeGroup(cluster.id(0), b)).value() == 5,
                        WAIT);
                assertEquals(1, machines.get(new NodeGroup(cluster.id(leaderA), a)).value());
                assertEquals(5, machines.get(new NodeGroup(cluster.id(leaderB), b)).value());
                clientA.execute(a, new Increment(3)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                clientB.execute(b, new Increment(7)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> machines.get(new NodeGroup(cluster.id(0), b)).value() == 12,
                        WAIT);
                assertEquals(4, machines.get(new NodeGroup(cluster.id(leaderA), a)).value());
            }
        }
    }

    @Test
    void slowStateMachineCallbackCompletesWithoutInterrupt(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        TypedWriteSettings settings = new TypedWriteSettings(2, 64,
                256, Duration.ofSeconds(30));
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters,
                settings, new DefaultCommandCodec())) {
            cluster.startAll();
            int leader = leader(cluster);
            counters.get(cluster.id(leader)).slowNext(Duration.ofMillis(25));
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(1)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                var view = cluster.server(leader).applyView(GROUP);
                assertEquals(GROUP, view.groupId());
                assertEquals(2, view.appliedIndex());
                assertEquals(1, counters.get(cluster.id(leader)).value());
            }
        }
    }

    @Test
    void restartWithCommittedTypedLogRebuildsBusinessState(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new Increment(10)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
            }
            cluster.stop(leader);
            cluster.start(leader);
            cluster.await(() -> counters.get(cluster.id(leader)).value() == 10
                    && cluster.server(leader).applyView(GROUP).appliedIndex()
                            == cluster.server(leader).view(GROUP).commitIndex(), WAIT);
        }
    }

    @Test
    void groupWithoutTypedStateMachineKeepsExistingRaftPath(@TempDir Path temporary)
            throws Exception {
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, election())) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int leader = cluster.leaderIndex();
            cluster.server(leader).append(ClusterHarness.GROUP, new byte[] {0, -1, 4})
                    .get(5, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(leader).view().commitIndex() == 2, WAIT);
            cluster.await(() -> cluster.server(leader).applyView(ClusterHarness.GROUP)
                    .appliedIndex() == 2, WAIT);
        }
    }

    @Test
    void shutdownCompletesPendingClientWriteWithoutFalseSuccess(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            Counter machine = counters.get(cluster.id(leader));
            machine.blockNext();
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                CompletableFuture<Long> write = client.execute(GROUP,
                        new Increment(10), Duration.ofSeconds(4)).toCompletableFuture();
                assertTrue(machine.awaitEntered());
                CompletableFuture<Void> closing = CompletableFuture.runAsync(
                        () -> cluster.stop(leader));
                try {
                    ExecutionException failure = assertThrows(ExecutionException.class,
                            () -> write.get(20, TimeUnit.SECONDS));
                    WriteStatus status = assertInstanceOf(WriteFailure.class,
                            failure.getCause()).status();
                    assertTrue(status == WriteStatus.UNKNOWN_OUTCOME
                            || status == WriteStatus.SERVER_STOPPED);
                } finally {
                    machine.release();
                }
                closing.get(20, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void largeCommandPayloadIsPreservedAndOversizeRejectedBeforeSend(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            byte[] large = new byte[16 * 1024];
            for (int index = 0; index < large.length; index++) large[index] = (byte) index;
            try (HyperRaftClient client = client(cluster, List.of(cluster.id(leader)))) {
                client.execute(GROUP, new BytesCommand(large)).toCompletableFuture()
                        .get(20, TimeUnit.SECONDS);
                cluster.await(() -> counters.size() == 3 && counters.values().stream()
                        .allMatch(counter -> counter.applied().size() == 1), WAIT);
                for (Counter machine : counters.values()) {
                    assertArrayEquals(large, ((BytesCommand) machine.applied().get(0)).bytes());
                }
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> client.execute(GROUP, new BytesCommand(new byte[33 * 1024]))
                                .toCompletableFuture().get(5, TimeUnit.SECONDS));
                assertInstanceOf(IllegalArgumentException.class, failure.getCause());
                assertEquals(2, cluster.server(leader).view(GROUP).lastLogIndex());
            }
        }
    }

    @Test
    void embeddedCompletionRunsOffStateAndCannotBlockFollowingApply(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            var server = cluster.server(leader);
            var machine = counters.get(cluster.id(leader));
            var codec = new DefaultCommandCodec();
            long term = server.view(GROUP).currentTerm();
            machine.blockNext();
            var first = server.writeLocally(GROUP, 1, codec.encode(new Increment(1)), term, WAIT);
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var callbackThread = new java.util.concurrent.atomic.AtomicReference<String>();
            var callback = first.thenAccept(response -> {
                callbackThread.set(Thread.currentThread().getName());
                assertEquals(WriteStatus.SUCCESS, response.status());
                assertTrue(server.applyView(GROUP).appliedIndex() >= response.logIndex());
                entered.countDown();
                try {
                    assertTrue(release.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new AssertionError(failure);
                }
            });
            try {
                assertTrue(machine.awaitEntered());
                assertFalse(first.isDone());
                machine.release();
                assertTrue(entered.await(20, TimeUnit.SECONDS));
                assertTrue(callbackThread.get().contains("write-results"));
                var second = server.writeLocally(GROUP, 2, codec.encode(new Increment(2)), term, WAIT);
                cluster.await(() -> server.applyView(GROUP).appliedIndex() >= 3, WAIT);
                assertEquals(3, machine.value());
                assertFalse(second.isDone(), "result worker is blocked but State must advance");
                release.countDown();
                callback.get(20, TimeUnit.SECONDS);
                assertEquals(WriteStatus.SUCCESS, second.get(20, TimeUnit.SECONDS).status());
                assertEquals(0, server.pendingWrites(GROUP));
            } finally {
                machine.release();
                release.countDown();
            }
        }
    }

    @Test
    void resultWorkerDeliversBeforeRetiringAllReadyReceipts(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            var server = cluster.server(leader);
            var machine = counters.get(cluster.id(leader));
            var codec = new DefaultCommandCodec();
            long term = server.view(GROUP).currentTerm();
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            machine.blockNext();
            var initial = server.writeLocally(GROUP, 1, codec.encode(new Increment(1)), term, WAIT);
            var blocker = initial.thenRun(() -> {
                entered.countDown();
                try {
                    assertTrue(release.await(20, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new AssertionError(failure);
                }
            });
            try {
                assertTrue(machine.awaitEntered());
                machine.release();
                assertTrue(entered.await(20, TimeUnit.SECONDS));
                var pendingAtFirstDelivery = new java.util.concurrent.atomic.AtomicInteger(-1);
                var responses = new java.util.ArrayList<CompletableFuture<?>>();
                for (int request = 2; request <= 33; request++) {
                    var response = server.writeLocally(GROUP, request,
                            codec.encode(new Increment(1)), term, WAIT);
                    if (request == 2) {
                        responses.add(response.thenAccept(value -> {
                            assertEquals(WriteStatus.SUCCESS, value.status());
                            pendingAtFirstDelivery.set(server.pendingWrites(GROUP));
                        }));
                    }
                    responses.add(response.thenAccept(value -> assertEquals(WriteStatus.SUCCESS, value.status())));
                }
                cluster.await(() -> server.applyView(GROUP).appliedIndex() >= 34, WAIT);
                assertEquals(32, server.pendingWrites(GROUP));
                release.countDown();
                blocker.get(20, TimeUnit.SECONDS);
                CompletableFuture.allOf(responses.toArray(CompletableFuture[]::new)).get(20, TimeUnit.SECONDS);
                assertEquals(31, pendingAtFirstDelivery.get(),
                        "the first ready response must precede every later receipt retirement");
                assertEquals(0, server.pendingWrites(GROUP));
                assertEquals(33, machine.value());
            } finally {
                machine.release();
                release.countDown();
            }
        }
    }

    @Test
    void resultReadyBacklogCrossesReceiptTurnsWithoutWaitingForDeadlines(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            var server = cluster.server(leader);
            var machine = counters.get(cluster.id(leader));
            var codec = new DefaultCommandCodec();
            long term = server.view(GROUP).currentTerm();
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            machine.blockNext();
            var initial = server.writeLocally(GROUP, 1, codec.encode(new Increment(1)), term, WAIT);
            var blocker = initial.thenRun(() -> {
                entered.countDown();
                try {
                    assertTrue(release.await(30, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new AssertionError(failure);
                }
            });
            try {
                assertTrue(machine.awaitEntered());
                machine.release();
                assertTrue(entered.await(20, TimeUnit.SECONDS));
                var responses = new ArrayList<CompletableFuture<?>>();
                for (int request = 2; request <= 130; request++) {
                    responses.add(server.writeLocally(GROUP, request,
                            codec.encode(new Increment(1)), term, Duration.ofMinutes(2))
                            .thenAccept(response -> assertEquals(WriteStatus.SUCCESS, response.status())));
                }
                cluster.await(() -> server.applyView(GROUP).appliedIndex() >= 131, WAIT);
                assertEquals(129, server.pendingWrites(GROUP));
                release.countDown();
                blocker.get(20, TimeUnit.SECONDS);
                CompletableFuture.allOf(responses.toArray(CompletableFuture[]::new))
                        .get(20, TimeUnit.SECONDS);
                assertEquals(0, server.pendingWrites(GROUP));
                assertEquals(130, machine.value());
            } finally {
                machine.release();
                release.countDown();
            }
        }
    }

    @Test
    void embeddedDeadlineReleasesCreditAndLateApplyCannotResurrectResult(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        var settings = new TypedWriteSettings(2, 64, 1, Duration.ofSeconds(30));
        var codec = new DefaultCommandCodec();
        try (ClusterHarness cluster = singleGroupCluster(temporary, counters, settings, codec)) {
            cluster.startAll();
            int leader = leader(cluster);
            var server = cluster.server(leader);
            var machine = counters.get(cluster.id(leader));
            long term = server.view(GROUP).currentTerm();
            machine.blockNext();
            var first = server.writeLocally(GROUP, 1, codec.encode(new Increment(1)), term,
                    Duration.ofSeconds(1));
            try {
                assertTrue(machine.awaitEntered());
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, first.get(5, TimeUnit.SECONDS).status());
                assertEquals(0, server.pendingWrites(GROUP));
                var second = server.writeLocally(GROUP, 2, codec.encode(new Increment(2)), term, WAIT);
                assertEquals(1, server.pendingWrites(GROUP));
                machine.release();
                assertEquals(WriteStatus.SUCCESS, second.get(20, TimeUnit.SECONDS).status());
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, first.join().status());
                assertEquals(3, machine.value());
            } finally {
                machine.release();
            }
        }
    }

    @Test
    void embeddedEarlierDeadlineWakesDispatcherWithoutWaitingForFirstReceipt(@TempDir Path temporary)
            throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            int leader = leader(cluster);
            var server = cluster.server(leader);
            var machine = counters.get(cluster.id(leader));
            var codec = new DefaultCommandCodec();
            long term = server.view(GROUP).currentTerm();
            machine.blockNext();
            var first = server.writeLocally(GROUP, 1, codec.encode(new Increment(1)), term, WAIT);
            try {
                assertTrue(machine.awaitEntered());
                var second = server.writeLocally(GROUP, 2, codec.encode(new Increment(2)), term,
                        Duration.ofMillis(250));
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, second.get(5, TimeUnit.SECONDS).status());
                assertFalse(first.isDone());
                assertEquals(1, server.pendingWrites(GROUP));
                machine.release();
                assertEquals(WriteStatus.SUCCESS, first.get(20, TimeUnit.SECONDS).status());
                cluster.await(() -> machine.value() == 3, WAIT);
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, second.join().status());
            } finally {
                machine.release();
            }
        }
    }

    @Test
    void embeddedOriginalTermFenceRejectsBeforeAppend(@TempDir Path temporary) throws Exception {
        Map<NodeId, Counter> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = cluster(temporary, counters)) {
            cluster.startAll();
            var server = cluster.server(leader(cluster));
            long before = server.view(GROUP).lastLogIndex();
            var response = server.writeLocally(GROUP, 1,
                    new DefaultCommandCodec().encode(new Increment(1)),
                    server.view(GROUP).currentTerm() + 1, WAIT).get(5, TimeUnit.SECONDS);
            assertEquals(WriteStatus.NOT_LEADER, response.status());
            assertEquals(before, server.view(GROUP).lastLogIndex());
            assertEquals(0, server.pendingWrites(GROUP));
        }
    }

    private static ClusterHarness cluster(Path temporary, Map<NodeId, Counter> counters) {
        return singleGroupCluster(temporary, counters, TypedWriteSettings.defaults(),
                new DefaultCommandCodec());
    }

    private static ClusterHarness singleGroupCluster(Path temporary,
                                                     Map<NodeId, Counter> counters,
                                                     TypedWriteSettings settings,
                                                     io.hyperraft.transport.codec.CommandCodec codec) {
        return ClusterHarness.typed(temporary, 3, election(), List.of(GROUP),
                (nodeId, groupId) -> {
                    Counter counter = new Counter();
                    counters.put(nodeId, counter);
                    return counter;
                }, codec, settings);
    }

    private static ClusterHarness multiGroupCluster(Path temporary, List<GroupId> groups,
            Map<NodeGroup, Counter> machines, TypedWriteSettings settings,
            io.hyperraft.transport.codec.CommandCodec codec) {
        return ClusterHarness.typed(temporary, 3, election(), groups,
                (nodeId, groupId) -> {
                    Counter counter = new Counter();
                    machines.put(new NodeGroup(nodeId, groupId), counter);
                    return counter;
                }, codec, settings);
    }

    private static ElectionConfig election() {
        return new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600),
                Duration.ofMillis(70));
    }

    private static HyperRaftClient client(ClusterHarness cluster, List<NodeId> bootstrap) {
        return client(cluster, bootstrap, 256);
    }

    private static HyperRaftClient client(ClusterHarness cluster, List<NodeId> bootstrap,
                                          int maxInflight) {
        return client(cluster, bootstrap, maxInflight, null);
    }

    private static HyperRaftClient client(ClusterHarness cluster, List<NodeId> bootstrap,
                                          int maxInflight, CommandCodec codec) {
        HyperRaftClient.Builder builder = HyperRaftClient.builder()
                .clusterId(ClusterHarness.CLUSTER)
                .discovery(cluster.discovery())
                .transport(new AeronTransportConfig(cluster.aeronDirectory(),
                        2001, 2048, 2000, false))
                .bootstrapNodes(bootstrap)
                .maxInflightRequests(maxInflight);
        if (codec != null) builder.commandCodec(codec);
        return builder.build();
    }

    private static int leader(ClusterHarness cluster) {
        return leader(cluster, GROUP);
    }

    private static int leader(ClusterHarness cluster, GroupId groupId) {
        cluster.await(() -> cluster.leaderIndex(groupId) >= 0
                && cluster.server(cluster.leaderIndex(groupId)).applyView(groupId)
                        .appliedIndex() >= 1, WAIT);
        return cluster.leaderIndex(groupId);
    }

    private static void sendPeer(ClusterHarness cluster, int target, PeerMessage message) {
        try (Aeron aeron = Aeron.connect(new Aeron.Context()
                .aeronDirectoryName(cluster.aeronDirectory()));
             Publication publication = aeron.addPublication(
                     "aeron:udp?endpoint=" + cluster.endpoint(target).host() + ":"
                             + cluster.endpoint(target).port(), 2001)) {
            UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
            cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
        }
    }

    private static void assertFailure(CompletableFuture<?> future, WriteStatus status)
            throws Exception {
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> future.get(20, TimeUnit.SECONDS));
        assertEquals(status, assertInstanceOf(WriteFailure.class, failure.getCause()).status());
    }

    public record Increment(long delta) implements Command<Long> {
    }

    public record Fail() implements Command<Long> {
    }

    public record BytesCommand(byte[] bytes) implements Command<Long> {
    }

    public enum Choice { FIRST, SECOND }

    public record AllFields(boolean enabled, byte tiny, short small, int number,
                            long large, float ratio, double measure, String text,
                            byte[] bytes, Choice choice) implements Command<Long> {
    }

    public static final class Unsupported implements Command<Long> {
    }

    private record NodeGroup(NodeId nodeId, GroupId groupId) {
    }

    private static final class Counter implements StateMachine {
        private volatile long value;
        private volatile CountDownLatch entered;
        private volatile CountDownLatch release;
        private final List<Command<?>> applied = Collections.synchronizedList(new ArrayList<>());
        private volatile long slowNextNanos;
        private volatile Runnable onApply;

        @Override
        public <R> R query(io.hyperraft.core.query.Query<R> query) {
            throw new UnsupportedOperationException("write tests do not issue Queries");
        }

        void onApply(Runnable action) {
            onApply = action;
        }

        void slowNext(Duration duration) {
            slowNextNanos = duration.toNanos();
        }

        void blockNext() {
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }

        boolean awaitEntered() throws InterruptedException {
            return entered.await(20, TimeUnit.SECONDS);
        }

        void release() {
            CountDownLatch gate = release;
            if (gate != null) gate.countDown();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            CountDownLatch gate = release;
            if (gate != null) {
                entered.countDown();
                try {
                    gate.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(exception);
                }
                release = null;
            }
            long pause = slowNextNanos;
            if (pause > 0) {
                slowNextNanos = 0;
                LockSupport.parkNanos(pause);
            }
            if (command instanceof Fail) throw new IllegalStateException("requested failure");
            if (command instanceof Increment increment) {
                value += increment.delta();
            } else if (command instanceof AllFields || command instanceof BytesCommand) {
                // The test state records the exact decoded Command below.
            } else {
                throw new IllegalArgumentException("unsupported Command");
            }
            applied.add(command);
            Runnable action = onApply;
            if (action != null) action.run();

            return (R) Long.valueOf(value);
        }

        long value() {
            return value;
        }

        List<Command<?>> applied() {
            synchronized (applied) {
                return List.copyOf(applied);
            }
        }
    }

    private static final class CountingCodec implements CommandCodec {
        private final AtomicInteger encodes = new AtomicInteger();
        private final AtomicInteger decodes = new AtomicInteger();
        private final Map<String, AtomicInteger> byThread = new ConcurrentHashMap<>();

        @Override
        public byte[] encode(Command<?> command) {
            encodes.incrementAndGet();
            return bytes(((Increment) command).delta());
        }

        @Override
        public Command<?> decode(byte[] payload) {
            if (payload.length != 9 || payload[0] != 0x55) {
                throw new IllegalArgumentException("custom codec payload");
            }
            decodes.incrementAndGet();
            byThread.computeIfAbsent(Thread.currentThread().getName(),
                    ignored -> new AtomicInteger()).incrementAndGet();
            return new Increment(ByteBuffer.wrap(payload, 1, 8).getLong());
        }

        int decodesFor(NodeId nodeId) {
            String prefix = "hyperraft-" + nodeId.value() + "-state-";
            return byThread.entrySet().stream()
                    .filter(item -> item.getKey().startsWith(prefix))
                    .mapToInt(item -> item.getValue().get()).sum();
        }

        static byte[] bytes(long value) {
            return ByteBuffer.allocate(9).put((byte) 0x55).putLong(value).array();
        }
    }
}
