package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.codec.DefaultCommandCodec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Real Server/transport acceptance scenarios for local replay and Raft rejoin. */
class RecoveryAcceptanceTest {
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Test
    void committedBusinessStateIsRebuiltBeforeRejoin(@TempDir Path root) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.write(2);
            cluster.write(3);
            cluster.awaitConverged(6, List.of(1L, 2L, 3L));
            long committed = cluster.nodeView(leader).commitIndex();

            cluster.restartNode(leader);
            assertEquals(List.of(1L, 2L, 3L), cluster.counter(leader).appliedAmounts());
            assertEquals(6, cluster.counter(leader).observedValue());
            assertTrue(cluster.nodeView(leader).commitIndex() >= committed);
            assertEquals(cluster.nodeView(leader).commitIndex(),
                    clusterNodeApplied(cluster, leader));
            cluster.awaitConverged(6, List.of(1L, 2L, 3L));
        }
    }

    @Test
    void durableUncommittedTailStaysOutOfRecoveredBusinessState(@TempDir Path root)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            for (int index = 0; index < 5; index++) {
                cluster.write(1);
            }
            cluster.awaitConverged(5, List.of(1L, 1L, 1L, 1L, 1L));
            long committed = cluster.nodeView(leader).commitIndex();
            NodeId id = cluster.nodeView(leader).nodeId();
            for (int node = 0; node < cluster.nodeCount(); node++) {
                cluster.stopNode(node);
            }

            FileLogStorage log = new FileLogStorage(root.resolve("storage"), id,
                    RaftClusterHarness.GROUP);
            long term = log.lastTerm();
            byte[] payload = new DefaultCommandCodec().encode(new CounterStateMachine.Add(100));
            log.append(List.of(
                    new LogEntry(committed + 1, term, payload),
                    new LogEntry(committed + 2, term, payload)));
            assertEquals(committed, log.commitIndex());

            cluster.startNode(leader);
            assertEquals(5, cluster.counter(leader).observedValue());
            assertEquals(List.of(1L, 1L, 1L, 1L, 1L),
                    cluster.counter(leader).appliedAmounts());
            assertEquals(committed, cluster.nodeView(leader).commitIndex());
            assertEquals(committed + 2, cluster.nodeView(leader).lastLogIndex());
            assertEquals(committed, clusterNodeApplied(cluster, leader));
        }
    }

    @Test
    void restartedFollowerCatchesUpAfterOfflineWrites(@TempDir Path root) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            int follower = cluster.followers().getFirst();
            cluster.connectClient(leader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));

            cluster.stopNode(follower);
            cluster.write(2);
            cluster.write(3);
            cluster.startNode(follower);
            cluster.awaitConverged(6, List.of(1L, 2L, 3L));
            assertEquals(cluster.nodeView(follower).commitIndex(),
                    clusterNodeApplied(cluster, follower));
        }
    }

    @Test
    void oldLeaderUncommittedSuffixIsRepairedAfterRecovery(@TempDir Path root)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            // Establish the initial committed prefix before the single business
            // write. A transient elected role alone cannot confirm a quorum.
            cluster.awaitCommitted(1);
            cluster.awaitApplied(1);
            int oldLeader = cluster.awaitLeader();
            cluster.connectClient(oldLeader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));
            long committed = cluster.nodeView(oldLeader).commitIndex();
            List<Integer> followers = cluster.followers();
            for (int follower : followers) {
                cluster.stopNode(follower);
            }
            LogEntry tail = cluster.appendLocally(oldLeader, 100);
            assertEquals(committed + 1, tail.index());
            assertEquals(committed, cluster.nodeView(oldLeader).commitIndex());
            assertEquals(1, cluster.counter(oldLeader).observedValue());
            cluster.stopNode(oldLeader);

            for (int follower : followers) {
                cluster.startNode(follower);
            }
            int newLeader = cluster.awaitNewLeader(oldLeader);
            cluster.connectClient(newLeader);
            cluster.write(2);
            cluster.startNode(oldLeader);
            cluster.awaitConverged(3, List.of(1L, 2L));
            assertEquals(List.of(1L, 2L), cluster.counter(oldLeader).appliedAmounts());
        }
    }

    @Test
    void oldLeaderRestartsAsFollowerAndConverges(@TempDir Path root) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int oldLeader = cluster.awaitLeader();
            cluster.connectClient(oldLeader);
            cluster.write(1);
            cluster.awaitConverged(1, List.of(1L));

            cluster.stopNode(oldLeader);
            int newLeader = cluster.awaitNewLeader(oldLeader);
            cluster.connectClient(newLeader);
            cluster.write(2);
            long newTerm = cluster.nodeView(newLeader).currentTerm();
            cluster.startNode(oldLeader);
            cluster.awaitConverged(3, List.of(1L, 2L));
            cluster.await(WAIT, () -> cluster.nodeView(oldLeader).currentTerm() >= newTerm);
            assertFalse(cluster.nodeView(oldLeader).role()
                    == io.hyperraft.consensus.leadership.ReplicaRole.LEADER);
        }
    }

    @Test
    void threeGroupsReplayIndependentCommittedState(@TempDir Path root) {
        List<GroupId> groups = List.of(new GroupId("a"), new GroupId("b"), new GroupId("c"));
        Map<GroupId, CounterStateMachine> counters = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = ClusterHarness.typed(
                root, 1, election(), groups,
                (node, group) -> {
                    CounterStateMachine counter = new CounterStateMachine();
                    counters.put(group, counter);
                    return counter;
                }, new DefaultCommandCodec(), TypedWriteSettings.defaults())) {
            for (int index = 0; index < groups.size(); index++) {
                GroupId group = groups.get(index);
                long term = index + 1;
                FileLogStorage log = new FileLogStorage(root.resolve("storage"), cluster.id(0), group);
                for (int entry = 1; entry <= index + 1; entry++) {
                    log.append(new LogEntry(entry, term, new DefaultCommandCodec().encode(
                            new CounterStateMachine.Add(1))));
                }
                log.commit(index + 1);
                new FileElectionMetadataStorage(root.resolve("storage"), cluster.id(0), group)
                        .save(new ElectionMetadata(term, null));
            }

            for (int restart = 0; restart < 3; restart++) {
                cluster.start(0);
                for (int index = 0; index < groups.size(); index++) {
                    GroupId group = groups.get(index);
                    assertEquals(index + 1, counters.get(group).observedValue());
                    assertEquals(java.util.Collections.nCopies(index + 1, 1L),
                            counters.get(group).appliedAmounts());
                    assertTrue(cluster.server(0).applyView(group).appliedIndex() >= index + 1);
                    assertTrue(cluster.server(0).view(group).currentTerm() >= index + 1);
                }
                cluster.stop(0);
            }
        }
    }

    @Test
    void corruptCommittedLogPreventsAnyProtocolStartup(@TempDir Path root) throws Exception {
        GroupId group = ClusterHarness.GROUP;
        try (ClusterHarness cluster = ClusterHarness.typed(
                root, 1, election(), List.of(group),
                (node, ignored) -> new CounterStateMachine(),
                new DefaultCommandCodec(), TypedWriteSettings.defaults())) {
            Path file = ReplicaStorageDirectory.at(root.resolve("storage"), cluster.id(0), group)
                    .path().resolve("log.data");
            Files.createDirectories(file.getParent());
            Files.write(file, new byte[] {1, 2, 3});

            RecoveryFailure failure =
                    assertThrows(RecoveryFailure.class, () -> cluster.start(0));
            assertEquals(RecoveryFailure.Reason.LOG_CORRUPTION, failure.reason());
            assertNull(cluster.server(0));
        }
    }

    private static long clusterNodeApplied(RaftClusterHarness cluster, int node) {
        return cluster.applyView(node).appliedIndex();
    }

    private static ElectionConfig election() {
        return new ElectionConfig(
                Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
    }
}
