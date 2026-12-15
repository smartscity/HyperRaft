package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

class ApplyPipelineIntegrationTest {
    private static final GroupId GROUP = ClusterHarness.GROUP;
    private static final GroupId A = new GroupId("group-a");
    private static final GroupId B = new GroupId("group-b");
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final ElectionConfig TIMING = new ElectionConfig(
            Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));

    @Test
    void leaderAppliesOnlyAfterCommit(@TempDir Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            LogEntry entry = append(cluster, leader, GROUP, new byte[] {1, 2, 3});
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() == 2,
                    WAIT);
            assertEquals(2, cluster.server(leader).view().commitIndex());
            assertEquals(List.of(entry), recorders.get(cluster.id(leader), GROUP).entries());
            assertEquals(ApplyStatus.RUNNING,
                    cluster.server(leader).applyView(GROUP).status());
        }
    }

    @Test
    void followersApplySameEntryAndPayload(@TempDir Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            LogEntry entry = append(cluster, leader, GROUP, new byte[] {7, 0, 8});
            awaitApplied(cluster, GROUP, 3, 1);
            for (int node = 0; node < 3; node++) {
                assertEquals(List.of(entry), recorders.get(cluster.id(node), GROUP).entries());
            }
        }
    }

    @Test
    void noQuorumKeepsLocalAppendUnapplied(@TempDir Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            for (int node = 0; node < 3; node++) {
                if (node != leader) {
                    cluster.stop(node);
                }
            }
            append(cluster, leader, GROUP, new byte[] {9});
            LockSupport.parkNanos(Duration.ofMillis(500).toNanos());
            assertEquals(2, cluster.server(leader).view().lastLogIndex());
            assertEquals(1, cluster.server(leader).applyView(GROUP).commitIndex());
            assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
            assertTrue(recorders.get(cluster.id(leader), GROUP).entries().isEmpty());
        }
    }

    @Test
    void everyReplicaAppliesEntriesInStrictIndexOrder(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            appendRange(cluster, leader, GROUP, 1, 5);
            awaitApplied(cluster, GROUP, 3, 5);
            for (int node = 0; node < 3; node++) {
                assertIndexes(recorders.get(cluster.id(node), GROUP), 1, 5);
            }
        }
    }

    @Test
    void commitJumpDrainsAllUnappliedIndices(@TempDir Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            appendRange(cluster, leader, GROUP, 1, 2);
            awaitApplied(cluster, GROUP, 3, 2);
            for (int node = 0; node < 3; node++) {
                if (node != leader) {
                    cluster.stop(node);
                }
            }
            appendRange(cluster, leader, GROUP, 3, 5);
            assertEquals(3, cluster.server(leader).applyView(GROUP).appliedIndex());
            assertEquals(3, cluster.server(leader).view().commitIndex());
            for (int node = 0; node < 3; node++) {
                if (node != leader) {
                    cluster.start(node);
                }
            }
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() == 6,
                    WAIT);
            assertIndexes(recorders.get(cluster.id(leader), GROUP), 1, 5);
        }
    }

    @Test
    void repeatedHeartbeatsDoNotReapplyCommittedEntries(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            appendRange(cluster, leader, GROUP, 1, 5);
            awaitApplied(cluster, GROUP, 3, 5);
            java.util.concurrent.locks.LockSupport.parkNanos(
                    Duration.ofMillis(500).toNanos());
            for (int node = 0; node < 3; node++) {
                assertIndexes(recorders.get(cluster.id(node), GROUP), 1, 5);
                assertEquals(6, cluster.server(node).applyView(GROUP).appliedIndex());
            }
        }
    }

    @Test
    void commitAdvancementDuringBlockedApplyIsNotLost(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 1)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            RecordingApplier blocked = recorders.get(cluster.id(leader), GROUP);
            blocked.blockAt(2);
            append(cluster, leader, GROUP, new byte[] {1});
            assertTrue(blocked.awaitEntered());
            try {
                appendRange(cluster, leader, GROUP, 2, 6);
                cluster.await(() -> cluster.server(leader).view().commitIndex() == 7, WAIT);
                assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
                assertTrue(cluster.server(leader).applyView(GROUP).pendingApply());
            } finally {
                blocked.release();
            }
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() == 7,
                    WAIT);
            assertIndexes(blocked, 1, 6);
        }
    }

    @Test
    void slowFollowerApplyDoesNotBlockReplicationOrCommit(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 1)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            int follower = (leader + 1) % 3;
            RecordingApplier blocked = recorders.get(cluster.id(follower), GROUP);
            blocked.blockAt(2);
            append(cluster, leader, GROUP, new byte[] {1});
            assertTrue(blocked.awaitEntered());
            try {
                appendRange(cluster, leader, GROUP, 2, 5);
                cluster.await(() -> cluster.server(follower).view().commitIndex() == 6,
                        WAIT);
                assertEquals(6, cluster.server(follower).view().lastLogIndex());
                assertEquals(1, cluster.server(follower).applyView(GROUP).appliedIndex());
                assertTrue(cluster.server(follower).running());
            } finally {
                blocked.release();
            }
            cluster.await(() -> cluster.server(follower).applyView(GROUP).appliedIndex() == 6,
                    WAIT);
            assertIndexes(blocked, 1, 5);
        }
    }

    @Test
    void applyFailureStopsAtFailedIndexWhileRaftContinues(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            RecordingApplier failing = recorders.get(cluster.id(leader), GROUP);
            appendBeforeApplyFailure(cluster, leader, GROUP, failing, 4, 5);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).status()
                    == ApplyStatus.APPLY_FAILED
                    && cluster.server(leader).view().commitIndex() == 6, WAIT);
            assertEquals(3, cluster.server(leader).applyView(GROUP).appliedIndex());
            assertEquals(4, cluster.server(leader).applyView(GROUP).failedIndex());
            assertTrue(cluster.server(leader).applyView(GROUP).failure()
                    .contains("APPLIER_FAILURE"));
            assertEquals(List.of(2L, 3L, 4L), failing.attemptedIndexes());
            assertEquals(List.of(2L, 3L), indexes(failing.entries()));
            var rejected = assertThrows(ExecutionException.class,
                    () -> append(cluster, leader, GROUP, new byte[] {6}));
            var failure = assertInstanceOf(RuntimeFailure.class, rejected.getCause());
            assertEquals(RuntimeFailure.Reason.APPLY_FAILED, failure.reason());
            assertEquals(6, cluster.server(leader).view().lastLogIndex());
            assertTrue(cluster.server(leader).running());
        }
    }

    @Test
    void oneGroupApplyFailureDoesNotStopAnotherGroup(@TempDir Path temporary)
            throws Exception {
        checkApplyIsolation(temporary);
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void optimizedWritesKeepApplyFailureLocalToItsGroup(@TempDir Path temporary) throws Exception {
        var previous = new java.util.LinkedHashMap<String, String>();
        try {
            for (String key : List.of("journalV2", "orderedWrites", "writePipeline", "adaptiveAck",
                    "efficientDispatch", "followerCoalescing", "batchPolicy", "multiReserve", "commitSharing",
                    "replicaIdle", "applyWakeup", "peerFanout", "compactEncoding", "leanPolling", "commitCarry")) {
                String name = "hyperraft.experimental." + key;
                previous.put(name, System.setProperty(name, "true"));
            }
            checkApplyIsolation(temporary);
        } finally {
            previous.forEach((key, value) -> {
                if (value == null) {
                    System.clearProperty(key);
                } else {
                    System.setProperty(key, value);
                }
            });
        }
    }

    /**
     * Fails A on a shared State stripe and checks the exact B business
     * history on every replica, including the node where A failed.
     */
    private static void checkApplyIsolation(Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(A, B), recorders, 1)) {
            cluster.startAll();
            int leaderA = awaitLeader(cluster, A);
            int leaderB = awaitLeader(cluster, B);
            appendBeforeApplyFailure(cluster, leaderA, A, recorders.get(cluster.id(0), A), 3, 3);
            cluster.await(() -> cluster.server(0).applyView(A).status() == ApplyStatus.APPLY_FAILED,
                    WAIT);
            for (int node = 0; node < cluster.size(); node++) {
                assertTrue(recorders.get(cluster.id(node), B).attemptedIndexes().isEmpty());
            }
            appendRange(cluster, leaderB, B, 1, 3);
            cluster.await(() -> cluster.server(0).applyView(A).status()
                    == ApplyStatus.APPLY_FAILED
                    && cluster.server(0).applyView(B).appliedIndex() == 4
                    && cluster.server(0).view(A).commitIndex() == 4
                    && cluster.server(0).view(B).commitIndex() == 4, WAIT);
            assertEquals(2, cluster.server(0).applyView(A).appliedIndex());
            assertEquals(4, cluster.server(0).view(A).commitIndex());
            assertEquals(4, cluster.server(0).view(B).commitIndex());
            assertIndexes(recorders.get(cluster.id(0), B), 1, 3);
            awaitApplied(cluster, B, 3, 3);
            for (int node = 0; node < cluster.size(); node++) {
                var recorder = recorders.get(cluster.id(node), B);
                assertEquals(List.of(2L, 3L, 4L), recorder.attemptedIndexes());
                var entries = recorder.entries();
                assertEquals(3, entries.size());
                for (int i = 0; i < entries.size(); i++) {
                    assertArrayEquals(new byte[] {(byte) (i + 1)}, entries.get(i).payload());
                }
            }
            assertTrue(cluster.server(0).running());
        }
    }

    @Test
    void uncommittedOrphanIsNeverAppliedBeforeReplacement(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int oldLeader = awaitLeader(cluster, GROUP);
            for (int node = 0; node < 3; node++) {
                if (node != oldLeader) {
                    cluster.stop(node);
                }
            }
            LogEntry orphan = append(cluster, oldLeader, GROUP, new byte[] {99});
            assertEquals(1, cluster.server(oldLeader).applyView(GROUP).appliedIndex());
            assertTrue(recorders.get(cluster.id(oldLeader), GROUP).entries().isEmpty());
            cluster.stop(oldLeader);
            for (int node = 0; node < 3; node++) {
                if (node != oldLeader) {
                    cluster.start(node);
                }
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            LogEntry replacement = append(cluster, newLeader, GROUP, new byte[] {42});
            assertEquals(orphan.index() + 1, replacement.index());
            assertTrue(replacement.term() > orphan.term());
            cluster.start(oldLeader);
            awaitApplied(cluster, GROUP, 3, 2);
            for (int node = 0; node < 3; node++) {
                assertEquals(List.of(replacement),
                        recorders.get(cluster.id(node), GROUP).entries());
            }
        }
    }

    @Test
    void conflictingUncommittedSuffixIsRepairedBeforeApply(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 5, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int oldLeader = awaitLeader(cluster, GROUP);
            appendRange(cluster, oldLeader, GROUP, 1, 2);
            awaitApplied(cluster, GROUP, 5, 2);
            int target = (oldLeader + 1) % 5;
            List<Integer> stopped = new ArrayList<>();
            for (int node = 0; node < 5; node++) {
                if (node != oldLeader && node != target) {
                    cluster.stop(node);
                    stopped.add(node);
                }
            }
            append(cluster, oldLeader, GROUP, new byte[] {88});
            append(cluster, oldLeader, GROUP, new byte[] {89});
            cluster.await(() -> cluster.server(target).view().lastLogIndex() == 5,
                    WAIT);
            RecordingApplier beforeRestart = recorders.get(cluster.id(target), GROUP);
            assertIndexes(beforeRestart, 1, 2);
            cluster.stop(oldLeader);
            cluster.stop(target);
            recorders.reset(cluster.id(target), GROUP);
            for (int node : stopped) {
                cluster.start(node);
            }
            cluster.await(() -> cluster.leaderIndex() >= 0, WAIT);
            int newLeader = cluster.leaderIndex();
            append(cluster, newLeader, GROUP, new byte[] {3});
            append(cluster, newLeader, GROUP, new byte[] {4});
            cluster.await(() -> cluster.server(newLeader).view().commitIndex() == 6,
                    WAIT);
            cluster.start(target);
            cluster.await(() -> cluster.server(target).applyView(GROUP).appliedIndex() == 6,
                    WAIT);
            RecordingApplier repaired = recorders.get(cluster.id(target), GROUP);
            assertEquals(List.of(2L, 3L, 5L, 6L), indexes(repaired.entries()));
            assertArrayEquals(new byte[] {3}, repaired.entries().get(2).payload());
            assertArrayEquals(new byte[] {4}, repaired.entries().get(3).payload());
            assertFalse(beforeRestart.entries().stream().anyMatch(entry ->
                    entry.payload()[0] == 88 || entry.payload()[0] == 89));
        }
    }

    @Test
    void survivingReplicasKeepApplyOrderThroughLeaderFailover(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int oldLeader = awaitLeader(cluster, GROUP);
            appendRange(cluster, oldLeader, GROUP, 1, 3);
            awaitApplied(cluster, GROUP, 3, 3);
            cluster.stop(oldLeader);
            cluster.await(() -> cluster.leaderIndex() >= 0
                    && cluster.leaderIndex() != oldLeader, WAIT);
            int newLeader = cluster.leaderIndex();
            appendRange(cluster, newLeader, GROUP, 4, 5, 2);
            for (int node = 0; node < 3; node++) {
                if (node != oldLeader) {
                    int survivor = node;
                    cluster.await(() -> cluster.server(survivor).applyView(GROUP)
                            .appliedIndex() == 7, WAIT);
                    assertEquals(List.of(2L, 3L, 4L, 6L, 7L),
                            indexes(recorders.get(cluster.id(node), GROUP).entries()));
                }
            }
        }
    }

    @Test
    void groupsApplyOnlyTheirOwnPayloads(@TempDir Path temporary) throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(A, B), recorders, 2)) {
            cluster.startAll();
            int leaderA = awaitLeader(cluster, A);
            int leaderB = awaitLeader(cluster, B);
            for (int index = 1; index <= 3; index++) {
                append(cluster, leaderA, A, new byte[] {65, (byte) index});
            }
            for (int index = 1; index <= 2; index++) {
                append(cluster, leaderB, B, new byte[] {66, (byte) index});
            }
            awaitApplied(cluster, A, 3, 3);
            awaitApplied(cluster, B, 3, 2);
            for (int node = 0; node < 3; node++) {
                assertIndexes(recorders.get(cluster.id(node), A), 1, 3);
                assertIndexes(recorders.get(cluster.id(node), B), 1, 2);
                assertTrue(recorders.get(cluster.id(node), A).entries().stream()
                        .allMatch(entry -> entry.payload()[0] == 65));
                assertTrue(recorders.get(cluster.id(node), B).entries().stream()
                        .allMatch(entry -> entry.payload()[0] == 66));
            }
        }
    }

    @Test
    void multipleStripesAllowParallelGroupsWhileKeepingEachOrdered(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(A, B), recorders, 2)) {
            cluster.startAll();
            int leaderA = awaitLeader(cluster, A);
            int leaderB = awaitLeader(cluster, B);
            int stripeA = cluster.server(0).applyView(A).executionStripe();
            int stripeB = cluster.server(0).applyView(B).executionStripe();
            assertNotEquals(stripeA, stripeB);
            RecordingApplier blockedA = recorders.get(cluster.id(0), A);
            blockedA.blockAt(2);
            append(cluster, leaderA, A, new byte[] {1});
            assertTrue(blockedA.awaitEntered());
            try {
                appendRange(cluster, leaderB, B, 1, 20);
                cluster.await(() -> cluster.server(0).applyView(B).appliedIndex() == 21,
                        WAIT);
                assertEquals(1, cluster.server(0).applyView(A).appliedIndex());
            } finally {
                blockedA.release();
            }
            appendRange(cluster, leaderA, A, 2, 20);
            awaitApplied(cluster, A, 3, 20);
            awaitApplied(cluster, B, 3, 20);
            assertIndexes(blockedA, 1, 20);
            assertIndexes(recorders.get(cluster.id(0), B), 1, 20);
        }
    }

    @Test
    void emptyHeartbeatPropagatesCommitAndSchedulesApply(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        ElectionConfig quiet = new ElectionConfig(Duration.ofSeconds(4),
                Duration.ofSeconds(5), Duration.ofMillis(100));
        try (ClusterHarness cluster = new ClusterHarness(temporary, 3, quiet,
                List.of(GROUP), recorders, 1)) {
            NodeId target = cluster.id(0);
            NodeId leader = cluster.id(1);
            FileLogStorage log = new FileLogStorage(temporary.resolve("storage"),
                    target, GROUP);
            List<LogEntry> entries = new ArrayList<>();
            for (int index = 1; index <= 5; index++) {
                entries.add(new LogEntry(index, 1, new byte[] {(byte) index}));
            }
            log.append(entries);
            new FileElectionMetadataStorage(temporary.resolve("storage"), target, GROUP)
                    .save(new ElectionMetadata(1, null));
            cluster.start(0);
            io.hyperraft.core.protocol.Replication firstHeartbeat =
                    new io.hyperraft.core.protocol.Replication(1, leader, 5, 1, 3,
                            List.of());
            send(cluster, 0, new PeerMessage(MessageType.REPLICATION, 30_999,
                    ClusterHarness.CLUSTER, GROUP, leader,
                    RaftPeerCodec.encode(firstHeartbeat)));
            cluster.await(() -> cluster.server(0).applyView(GROUP).appliedIndex() == 3,
                    WAIT);
            assertEquals(3, cluster.server(0).applyView(GROUP).commitIndex());
            assertEquals(List.of(1L, 2L, 3L),
                    indexes(recorders.get(target, GROUP).entries()));
            io.hyperraft.core.protocol.Replication heartbeat =
                    new io.hyperraft.core.protocol.Replication(1, leader, 5, 1, 5,
                            List.of());
            PeerMessage message = new PeerMessage(MessageType.REPLICATION, 31_000,
                    ClusterHarness.CLUSTER, GROUP, leader,
                    RaftPeerCodec.encode(heartbeat));
            send(cluster, 0, message);
            cluster.await(() -> cluster.server(0).applyView(GROUP).appliedIndex() == 5,
                    WAIT);
            assertEquals(5, cluster.server(0).view().lastLogIndex());
            assertEquals(5, cluster.server(0).view().commitIndex());
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L),
                    indexes(recorders.get(target, GROUP).entries()));
        }
    }

    @Test
    void opaquePayloadBytesReachEveryApplierUnchanged(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 2)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            byte[] large = new byte[16 * 1024];
            for (int index = 0; index < large.length; index++) {
                large[index] = (byte) index;
            }
            List<byte[]> payloads = List.of(new byte[0], new byte[] {1},
                    new byte[] {0, -1, 0, 7}, large);
            for (byte[] payload : payloads) {
                append(cluster, leader, GROUP, payload);
            }
            awaitApplied(cluster, GROUP, 3, payloads.size());
            for (int node = 0; node < 3; node++) {
                List<LogEntry> applied = recorders.get(cluster.id(node), GROUP).entries();
                for (int index = 0; index < payloads.size(); index++) {
                    assertArrayEquals(payloads.get(index), applied.get(index).payload());
                }
            }
        }
    }

    @Test
    void shutdownStopsApplySchedulingAndStateThreads(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(A, B), recorders, 2)) {
            cluster.startAll();
            append(cluster, awaitLeader(cluster, A), A, new byte[] {1});
            append(cluster, awaitLeader(cluster, B), B, new byte[] {2});
            awaitApplied(cluster, A, 3, 1);
            awaitApplied(cluster, B, 3, 1);
            HyperRaftServer stopped = cluster.server(0);
            int beforeA = recorders.get(cluster.id(0), A).entries().size();
            int beforeB = recorders.get(cluster.id(0), B).entries().size();
            cluster.stop(0);
            assertEquals(ApplyStatus.STOPPED, stopped.applyView(A).status());
            assertEquals(ApplyStatus.STOPPED, stopped.applyView(B).status());
            assertFalse(stopped.applyView(A).pendingApply());
            assertFalse(stopped.applyView(B).pendingApply());
            LockSupport.parkNanos(Duration.ofMillis(300).toNanos());
            assertEquals(beforeA, recorders.get(cluster.id(0), A).entries().size());
            assertEquals(beforeB, recorders.get(cluster.id(0), B).entries().size());
            assertFalse(hasThreadPrefix("hyperraft-node-1-state-"));
        }
    }

    @Test
    void thousandEntryCommitBurstCoalescesOneGroupTask(@TempDir Path temporary)
            throws Exception {
        Recorders recorders = new Recorders();
        try (ClusterHarness cluster = cluster(temporary, 3, List.of(GROUP), recorders, 1)) {
            cluster.startAll();
            int leader = awaitLeader(cluster, GROUP);
            RecordingApplier blocked = recorders.get(cluster.id(leader), GROUP);
            blocked.blockAt(2);
            append(cluster, leader, GROUP, new byte[] {1});
            assertTrue(blocked.awaitEntered());
            try {
                appendRange(cluster, leader, GROUP, 2, 1000);
                cluster.await(() -> cluster.server(leader).view().commitIndex() == 1001,
                        Duration.ofSeconds(120));
                assertEquals(1, cluster.server(leader).applyView(GROUP).appliedIndex());
                assertTrue(cluster.server(leader).applyView(GROUP).pendingApply());
            } finally {
                blocked.release();
            }
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex() == 1001,
                    Duration.ofSeconds(120));
            assertIndexes(blocked, 1, 1000);
        }
    }

    private static void send(ClusterHarness cluster, int target, PeerMessage message) {
        try (Aeron aeron = Aeron.connect(new Aeron.Context()
                .aeronDirectoryName(cluster.aeronDirectory()));
             Publication publication = aeron.addPublication(
                     "aeron:udp?endpoint=" + cluster.endpoint(target).host() + ":"
                             + cluster.endpoint(target).port(), 2001)) {
            UnsafeBuffer bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
            cluster.await(() -> publication.offer(bytes) > 0, Duration.ofSeconds(3));
        }
    }

    private static boolean hasThreadPrefix(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(thread ->
                thread.isAlive() && thread.getName().startsWith(prefix));
    }

    private static ClusterHarness cluster(Path temporary, int nodes, List<GroupId> groups,
                                          Recorders recorders, int stripes) {
        return new ClusterHarness(temporary, nodes, TIMING, groups, recorders, stripes);
    }

    private static int awaitLeader(ClusterHarness cluster, GroupId group) {
        cluster.await(() -> cluster.leaderIndex(group) >= 0
                && cluster.activeViews(group).size() == cluster.size()
                && cluster.server(cluster.leaderIndex(group)).applyView(group)
                        .appliedIndex() >= 1, WAIT);
        return cluster.leaderIndex(group);
    }

    private static void awaitApplied(ClusterHarness cluster, GroupId group,
                                     int nodes, long index) {
        cluster.await(() -> cluster.activeViews(group).size() == nodes
                && cluster.activeViews(group).stream().allMatch(view ->
                        cluster.server(nodeIndex(view.nodeId())).applyView(group)
                                .appliedIndex() >= index + 1), WAIT);
    }

    /**
     * Admits the intended suffix before the callback publishes the failure.
     * Subsequent requests on a failed Leader are correctly rejected.
     */
    private static void appendBeforeApplyFailure(ClusterHarness cluster, int leader, GroupId group,
                                                  RecordingApplier applier, int failedIndex,
                                                  int lastRequest) throws Exception {
        applier.blockAt(failedIndex);
        applier.failAt(failedIndex);
        try {
            appendRange(cluster, leader, group, 1, lastRequest);
            assertTrue(applier.awaitEntered());
        } finally {
            applier.release();
        }
    }

    private static LogEntry append(ClusterHarness cluster, int leader, GroupId group,
                                   byte[] payload) throws Exception {
        return cluster.server(leader).append(group, payload).get(5, TimeUnit.SECONDS);
    }

    private static void appendRange(ClusterHarness cluster, int leader, GroupId group,
                                    int first, int last) throws Exception {
        appendRange(cluster, leader, group, first, last, 1);
    }

    private static void appendRange(ClusterHarness cluster, int leader, GroupId group,
                                    int first, int last, int offset) throws Exception {
        for (int index = first; index <= last; index++) {
            assertEquals(index + offset, append(cluster, leader, group,
                    new byte[] {(byte) index}).index(), () -> "replicas " + cluster.activeViews(group));
        }
    }

    private static void assertIndexes(RecordingApplier applier, int first, int last) {
        List<Long> actual = indexes(applier.entries());
        assertEquals(last - first + 1, actual.size());
        long previous = 0;
        for (long index : actual) {
            assertTrue(index > previous, "business apply indices must increase");
            previous = index;
        }
    }

    private static List<Long> indexes(List<LogEntry> entries) {
        return entries.stream().map(LogEntry::index).toList();
    }

    private static int nodeIndex(NodeId nodeId) {
        return Integer.parseInt(nodeId.value().substring("node-".length())) - 1;
    }

    private static final class Recorders
            implements BiFunction<NodeId, GroupId, CommittedEntryApplier> {
        private final Map<String, RecordingApplier> appliers = new ConcurrentHashMap<>();

        @Override
        public RecordingApplier apply(NodeId nodeId, GroupId groupId) {
            return appliers.computeIfAbsent(key(nodeId, groupId), ignored ->
                    new RecordingApplier());
        }

        RecordingApplier get(NodeId nodeId, GroupId groupId) {
            return appliers.get(key(nodeId, groupId));
        }

        void reset(NodeId nodeId, GroupId groupId) {
            appliers.remove(key(nodeId, groupId));
        }

        private static String key(NodeId nodeId, GroupId groupId) {
            return nodeId.value() + "/" + groupId.value();
        }
    }

    private static final class RecordingApplier implements CommittedEntryApplier {
        private final List<LogEntry> completed = new ArrayList<>();
        private final List<Long> attempted = new ArrayList<>();
        private volatile long failAt = -1;
        private volatile long blockAt = -1;
        private volatile CountDownLatch entered = new CountDownLatch(1);
        private volatile CountDownLatch release = new CountDownLatch(0);

        @Override
        public void apply(LogEntry entry) throws Exception {
            synchronized (this) {
                attempted.add(entry.index());
            }
            if (entry.index() == blockAt) {
                entered.countDown();
                release.await();
            }
            if (entry.index() == failAt) {
                throw new IllegalStateException("injected failure at " + entry.index());
            }
            synchronized (this) {
                completed.add(entry);
            }
        }

        void blockAt(long index) {
            blockAt = index;
            entered = new CountDownLatch(1);
            release = new CountDownLatch(1);
        }

        void failAt(long index) {
            failAt = index;
        }

        boolean awaitEntered() throws InterruptedException {
            return entered.await(5, TimeUnit.SECONDS);
        }

        void release() {
            release.countDown();
        }

        synchronized List<LogEntry> entries() {
            return List.copyOf(completed);
        }

        synchronized List<Long> attemptedIndexes() {
            return List.copyOf(attempted);
        }
    }
}
