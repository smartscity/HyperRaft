package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Semantics originate in Raft and pinned upstream scenarios, not runtime methods. */
final class RaftSemanticAcceptanceTest {
    @Test
    void loneReachableVoter_cannotElectLeader(@TempDir Path temporary) {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 3)) {
            cluster.startNode(0);
            long deadline = System.nanoTime() + Duration.ofMillis(1300).toNanos();
            while (System.nanoTime() < deadline) {
                assertFalse(cluster.nodeView(0).role() == ReplicaRole.LEADER);
                LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
            }
        }
    }

    @Test
    void leaderFailure_withSurvivingMajorityElectsHigherTermLeader(@TempDir Path temporary) {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 3)) {
            cluster.startCluster();
            int former = cluster.awaitLeader();
            long formerTerm = cluster.nodeView(former).currentTerm();
            cluster.stopNode(former);
            int successor = cluster.awaitNewLeader(former);
            assertNotEquals(former, successor);
            assertTrue(cluster.nodeView(successor).currentTerm() > formerTerm);
            assertEquals(1, cluster.groupView().stream()
                    .filter(view -> view.role() == ReplicaRole.LEADER).count());
        }
    }

    @Test
    void committedWrites_areOrderedAndVisibleToLinearizableRead(@TempDir Path temporary)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            long initialCommit = cluster.nodeView(leader).commitIndex();
            assertEquals(2L, cluster.write(2));
            long firstIndex = cluster.applyView(leader).appliedIndex();
            long firstCommit = cluster.nodeView(leader).commitIndex();
            assertTrue(firstCommit >= initialCommit);
            assertEquals(5L, cluster.write(3));
            assertEquals(firstIndex + 1, cluster.applyView(leader).appliedIndex());
            long secondCommit = cluster.nodeView(leader).commitIndex();
            assertTrue(secondCommit >= firstCommit);
            assertEquals(6L, cluster.write(1));
            assertEquals(firstIndex + 2, cluster.applyView(leader).appliedIndex());
            assertTrue(cluster.nodeView(leader).commitIndex() >= secondCommit);
            assertEquals(6, cluster.query());
            cluster.awaitConverged(6, List.of(2L, 3L, 1L));
        }
    }

    @Test
    void leaderFailure_preservesCommittedBusinessHistoryAndContinuesWrites(
            @TempDir Path temporary) throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 3)) {
            cluster.startCluster();
            int former = cluster.awaitLeader();
            cluster.connectClient(former);
            cluster.write(4);
            cluster.awaitConverged(4, List.of(4L));

            cluster.stopNode(former);
            int successor = cluster.awaitNewLeader(former);
            cluster.connectClient(successor);
            assertEquals(4, cluster.query());
            cluster.write(3);
            for (int node = 0; node < cluster.nodeCount(); node++) {
                if (node != former) {
                    int survivor = node;
                    cluster.await(Duration.ofSeconds(20), () ->
                            cluster.counter(survivor).appliedAmounts()
                                    .equals(List.of(4L, 3L)));
                    assertEquals(7, cluster.counter(node).observedValue());
                }
            }
        }
    }

    @Test
    void isolatedVoter_writeCannotReturnCommittedSuccess(@TempDir Path temporary)
            throws Exception {
        try (RaftClusterHarness cluster = new RaftClusterHarness(temporary, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitLeader();
            cluster.connectClient(leader);
            cluster.write(1);
            long committedBefore = cluster.nodeView(leader).commitIndex();
            for (int node = 0; node < cluster.nodeCount(); node++) {
                if (node != leader) cluster.stopNode(node);
            }
            assertThrows(ExecutionException.class, () -> cluster.writeAsync(7,
                    Duration.ofMillis(500)).get(5, TimeUnit.SECONDS));
            assertEquals(committedBefore, cluster.nodeView(leader).commitIndex());
            assertEquals(1, cluster.counter(leader).observedValue());
            assertEquals(List.of(1L), cluster.counter(leader).appliedAmounts());
        }
    }
}
