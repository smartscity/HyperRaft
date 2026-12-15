package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.transport.peer.MessageType;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Live, observable Raft acceptance with deterministic faults around real Aeron. */
final class FaultRaftAcceptanceTest {
    private static final GroupId ELECTION = new GroupId("fault-election");
    private static final GroupId DUPLICATE = new GroupId("fault-duplicate");
    private static final GroupId STALE = new GroupId("fault-stale");
    private static final GroupId A = new GroupId("fault-multi-a");
    private static final GroupId B = new GroupId("fault-multi-b");
    private static final GroupId C = new GroupId("fault-multi-c");

    @Test
    void minorityLeaderCannotCommitAndMajorityConvergesAfterHeal(@TempDir Path temporary)
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-ELECT-012", temporary, 3, List.of(ELECTION))) {
            cluster.start();
            int oldLeader = cluster.awaitLeader(ELECTION);
            byte[] base = bytes("base");
            byte[] minority = bytes("minority");
            byte[] majority = bytes("majority");
            cluster.write(ELECTION, base);
            cluster.awaitConverged(ELECTION, base);
            long oldTerm = cluster.view(oldLeader, ELECTION).currentTerm();
            long oldCommit = cluster.view(oldLeader, ELECTION).commitIndex();

            cluster.isolate(oldLeader);
            long isolatedIndex = cluster.append(oldLeader, ELECTION, minority).index();
            assertTrue(isolatedIndex > oldCommit);
            int successor = awaitLeaderExcept(cluster, ELECTION, oldLeader);
            assertTrue(cluster.view(successor, ELECTION).currentTerm() > oldTerm,
                    cluster.diagnostics("majority term", ELECTION));
            assertEquals(oldCommit, cluster.view(oldLeader, ELECTION).commitIndex(),
                    cluster.diagnostics("minority commit", ELECTION));

            long majorityIndex = cluster.append(successor, ELECTION, majority).index();
            int other = 3 - oldLeader - successor;
            cluster.awaitCommitted(ELECTION, majorityIndex, successor, other);
            assertEquals(oldCommit, cluster.view(oldLeader, ELECTION).commitIndex(),
                    cluster.diagnostics("minority committed independently", ELECTION));

            cluster.heal();
            cluster.awaitConverged(ELECTION, base, majority);
            cluster.await("old leader steps down", ELECTION,
                    () -> cluster.view(oldLeader, ELECTION).role() != ReplicaRole.LEADER
                            && cluster.view(oldLeader, ELECTION).currentTerm() > oldTerm);
            for (int index = 0; index < 3; index++) {
                assertTrue(cluster.view(index, ELECTION).commitIndex() >= majorityIndex);
                assertEquals(majorityIndex, cluster.view(index, ELECTION).lastLogIndex());
            }
        }
    }

    @Test
    void duplicateReplicationAndAckApplyBusinessCommandOnce(@TempDir Path temporary)
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-LOG-005", temporary, 3, List.of(DUPLICATE))) {
            cluster.start();
            int leader = cluster.awaitLeader(DUPLICATE);
            byte[] first = bytes("first");
            byte[] second = bytes("second");
            cluster.duplicate(envelope -> envelope.message().groupId().equals(DUPLICATE)
                    && (nonemptyReplication(envelope.message())
                    || envelope.message().type() == MessageType.REPLICATION_RESULT));
            long firstIndex = cluster.write(DUPLICATE, first).index();
            long secondIndex = cluster.write(DUPLICATE, second).index();
            cluster.awaitConverged(DUPLICATE, first, second);
            assertEquals(firstIndex + 1, secondIndex);
            assertTrue(cluster.duplicateCount() > 0,
                    cluster.diagnostics("no duplicate delivery", DUPLICATE));
            cluster.await("duplicate replication and ACK delivered", DUPLICATE,
                    () -> cluster.duplicateDeliveries(MessageType.REPLICATION) > 0
                            && cluster.duplicateDeliveries(MessageType.REPLICATION_RESULT) > 0);
            for (int index = 0; index < 3; index++) {
                assertEquals(List.of(firstIndex, secondIndex),
                        cluster.ledger(index, DUPLICATE).indices());
                assertEquals(secondIndex, cluster.view(index, DUPLICATE).lastLogIndex());
                assertTrue(cluster.view(index, DUPLICATE).commitIndex() <= secondIndex);
                assertTrue(cluster.applied(index, DUPLICATE) <= secondIndex);
                if (index != leader) {
                    assertTrue(cluster.progress(leader, DUPLICATE, index).matchIndex()
                            <= secondIndex);
                }
            }
        }
    }

    @Test
    void delayedOldTermReplicationCannotOverwriteNewLeaderHistory(@TempDir Path temporary)
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-LOG-006", temporary, 3, List.of(STALE))) {
            cluster.start();
            int oldLeader = cluster.awaitLeader(STALE);
            byte[] base = bytes("base");
            byte[] stale = bytes("stale");
            byte[] newer = bytes("newer");
            cluster.write(STALE, base);
            cluster.awaitConverged(STALE, base);
            long oldTerm = cluster.view(oldLeader, STALE).currentTerm();
            long oldCommit = cluster.view(oldLeader, STALE).commitIndex();
            int delayedTarget = (oldLeader + 1) % 3;
            int droppedTarget = (oldLeader + 2) % 3;
            AtomicBoolean requestCaptured = new AtomicBoolean();
            AtomicBoolean ackCaptured = new AtomicBoolean();
            cluster.delay(envelope -> envelope.message().groupId().equals(STALE)
                    && envelope.source().equals(cluster.node(delayedTarget))
                        && envelope.target().equals(cluster.node(oldLeader))
                        && envelope.message().type() == MessageType.REPLICATION_RESULT
                        && ackCaptured.compareAndSet(false, true));
            cluster.await("old-term ACK captured", STALE,
                    () -> ackCaptured.get() && cluster.delayedCount() == 1);
            cluster.delay(envelope -> {
                boolean match = envelope.message().groupId().equals(STALE)
                        && envelope.source().equals(cluster.node(oldLeader))
                        && envelope.target().equals(cluster.node(delayedTarget))
                        && nonemptyReplication(envelope.message());
                if (match) {
                    requestCaptured.set(true);
                }
                return match;
            });
            cluster.drop(envelope -> envelope.message().groupId().equals(STALE)
                    && envelope.source().equals(cluster.node(oldLeader))
                    && envelope.target().equals(cluster.node(droppedTarget))
                    && nonemptyReplication(envelope.message()));
            cluster.append(oldLeader, STALE, stale);
            try {
                cluster.await("old replication delayed", STALE,
                        () -> requestCaptured.get() && ackCaptured.get()
                                && cluster.delayedCount() >= 2 && cluster.droppedCount() > 0);
            } catch (AssertionError failure) {
                throw new AssertionError("requestCaptured=" + requestCaptured
                        + " ackCaptured=" + ackCaptured + " oldCommit=" + oldCommit,
                        failure);
            }
            assertEquals(oldCommit, cluster.view(oldLeader, STALE).commitIndex());

            cluster.isolate(oldLeader);
            cluster.clearRules();
            int successor = awaitLeaderExcept(cluster, STALE, oldLeader);
            assertTrue(cluster.view(successor, STALE).currentTerm() > oldTerm);
            long newerIndex = cluster.append(successor, STALE, newer).index();
            cluster.awaitCommitted(STALE, newerIndex, delayedTarget, droppedTarget);
            long successorTerm = cluster.view(successor, STALE).currentTerm();

            cluster.heal();
            cluster.releaseDelayed();
            cluster.awaitConverged(STALE, base, newer);
            cluster.await("old leader relinquishes stale term", STALE,
                    () -> cluster.view(oldLeader, STALE).role() != ReplicaRole.LEADER);
            assertTrue(cluster.networkReleasedForTest() >= 2);
            assertNull(cluster.progress(oldLeader, STALE, delayedTarget));
            for (int index = 0; index < 3; index++) {
                assertTrue(cluster.view(index, STALE).currentTerm() >= successorTerm);
                assertTrue(cluster.view(index, STALE).commitIndex() >= newerIndex);
                assertEquals(newerIndex, cluster.view(index, STALE).lastLogIndex());
            }
            int currentLeader = cluster.leader(STALE);
            assertTrue(currentLeader >= 0);
            for (int index = 0; index < 3; index++) {
                if (index != currentLeader) {
                    assertTrue(cluster.progress(currentLeader, STALE, index).matchIndex()
                            <= cluster.view(currentLeader, STALE).lastLogIndex());
                }
            }
        }
    }

    @Test
    void distinctGroupLeadersAndGroupScopedFailoverStayIsolated(@TempDir Path temporary)
            throws Exception {
        for (int repetition = 0; repetition < 5; repetition++) {
            verifyIndependentLeaders(temporary.resolve("repetition-" + repetition));
        }
    }

    private void verifyIndependentLeaders(Path temporary) throws Exception {
        Map<GroupId, Integer> preferred = Map.of(A, 0, B, 1, C, 2);
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "HR-MULTI-005", temporary, 3, List.of(A, B, C))) {
            cluster.drop(envelope -> envelope.message().type() == MessageType.VOTE
                    && !RaftPeerCodec.vote(envelope.message().payload()).candidateId()
                            .equals(cluster.node(preferred.get(envelope.message().groupId()))));
            cluster.start();
            for (GroupId group : List.of(A, B, C)) {
                int expectedLeader = preferred.get(group);
                cluster.await("preferred leader committed and acknowledged by every replica", group, () -> {
                    if (cluster.leader(group) != expectedLeader) {
                        return false;
                    }
                    var leader = cluster.view(expectedLeader, group);
                    if (leader.lastLogIndex() == 0 || leader.lastLogTerm() != leader.currentTerm()
                            || leader.commitIndex() != leader.lastLogIndex()) {
                        return false;
                    }
                    for (int node = 0; node < cluster.size(); node++) {
                        var peer = cluster.view(node, group);
                        if (peer.currentTerm() != leader.currentTerm()
                                || !leader.nodeId().equals(peer.leaderId())
                                || peer.commitIndex() < leader.commitIndex()) {
                            return false;
                        }
                    }
                    return true;
                });
            }
            cluster.clearRules();
            byte[] a = bytes("a");
            byte[] b = bytes("b");
            byte[] c = bytes("c");
            cluster.write(A, a);
            cluster.write(B, b);
            cluster.write(C, c);
            cluster.awaitConverged(A, a);
            cluster.awaitConverged(B, b);
            cluster.awaitConverged(C, c);
            for (GroupId group : List.of(A, B, C)) {
                assertEquals(preferred.get(group), cluster.leader(group),
                        () -> cluster.diagnostics("before fault injection", group));
            }
            long bTerm = cluster.view(1, B).currentTerm();
            long cTerm = cluster.view(2, C).currentTerm();
            long bLast = cluster.view(1, B).lastLogIndex();
            long cLast = cluster.view(2, C).lastLogIndex();
            long bCommit = cluster.view(1, B).commitIndex();
            long cCommit = cluster.view(2, C).commitIndex();
            long bApplied = cluster.applied(1, B);
            long cApplied = cluster.applied(2, C);
            cluster.isolate(A, 0);
            awaitLeaderExcept(cluster, A, 0);
            assertEquals(bLast, cluster.view(1, B).lastLogIndex());
            assertEquals(cLast, cluster.view(2, C).lastLogIndex());
            assertEquals(bCommit, cluster.view(1, B).commitIndex());
            assertEquals(cCommit, cluster.view(2, C).commitIndex());
            assertEquals(bApplied, cluster.applied(1, B));
            assertEquals(cApplied, cluster.applied(2, C));
            byte[] a2 = bytes("a2");
            byte[] b2 = bytes("b2");
            byte[] c2 = bytes("c2");
            int aSuccessor = awaitLeaderExcept(cluster, A, 0);
            long aIndex = cluster.append(aSuccessor, A, a2).index();
            cluster.awaitCommitted(A, aIndex, 1, 2);
            cluster.write(B, b2);
            cluster.write(C, c2);
            assertEquals(bTerm, cluster.view(1, B).currentTerm());
            assertEquals(cTerm, cluster.view(2, C).currentTerm());
            assertEquals(1, cluster.leader(B), () -> cluster.diagnostics("after A isolation", B));
            assertEquals(2, cluster.leader(C), () -> cluster.diagnostics("after A isolation", C));
            cluster.heal();
            cluster.awaitConverged(A, a, a2);
            cluster.awaitConverged(B, b, b2);
            cluster.awaitConverged(C, c, c2);
            for (int index = 0; index < 3; index++) {
                assertEquals(bLast + 1, cluster.view(index, B).lastLogIndex());
                assertEquals(cLast + 1, cluster.view(index, C).lastLogIndex());
                assertTrue(cluster.view(index, B).commitIndex() >= bCommit + 1);
                assertTrue(cluster.view(index, C).commitIndex() >= cCommit + 1);
                assertTrue(cluster.applied(index, B) >= bApplied + 1);
                assertTrue(cluster.applied(index, C) >= cApplied + 1);
            }
        }
    }

    @Test
    void delayedOldTermAndRestartDoNotCrossGroupDurableHistories(@TempDir Path temporary)
            throws Exception {
        try (FaultClusterHarness cluster = new FaultClusterHarness(
                "MULTI-FAULT-COMBINED", temporary, 3, List.of(A, B))) {
            cluster.start();
            cluster.awaitInitialElections();
            int oldLeader = cluster.awaitLeader(A);
            int coldLeader = cluster.awaitLeader(B);
            byte[] base = bytes("base-a");
            byte[] coldBase = bytes("base-b");
            byte[] stale = bytes("stale-uncommitted");
            byte[] majority = bytes("majority-a");
            byte[] coldDuring = bytes("cold-during-partition");
            byte[] coldAfter = bytes("cold-after-restart");
            cluster.write(A, base);
            cluster.write(B, coldBase);
            cluster.awaitConverged(A, base);
            cluster.awaitConverged(B, coldBase);
            long oldCommit = cluster.view(oldLeader, A).commitIndex();
            long coldTerm = cluster.view(coldLeader, B).currentTerm();
            cluster.delay(envelope -> envelope.message().groupId().equals(A)
                    && envelope.source().equals(cluster.node(oldLeader))
                    && nonemptyReplication(envelope.message()));
            cluster.append(oldLeader, A, stale);
            cluster.await("stale A requests captured", A, () -> cluster.delayedCount() > 0);
            cluster.isolate(A, oldLeader);
            cluster.clearRules();
            // B makes real durable progress while A's old leader cannot reach a quorum.
            cluster.write(B, coldDuring);
            cluster.awaitConverged(B, coldBase, coldDuring);
            assertEquals(coldTerm, cluster.view(coldLeader, B).currentTerm());
            int successor = awaitLeaderExcept(cluster, A, oldLeader);
            assertEquals(oldCommit, cluster.view(oldLeader, A).commitIndex());
            long index = cluster.append(successor, A, majority).index();
            cluster.awaitCommitted(A, index, successor, 3 - successor - oldLeader);
            cluster.heal();
            cluster.releaseDelayed();
            cluster.awaitConverged(A, base, majority);
            // Release queued packets while their original transport is alive, then
            // verify restart/replay of the repaired durable histories.
            cluster.stopNode(oldLeader);
            cluster.startNode(oldLeader);
            cluster.awaitConverged(A, base, majority);
            cluster.write(B, coldAfter);
            cluster.awaitConverged(B, coldBase, coldDuring, coldAfter);
            assertTrue(cluster.networkReleasedForTest() > 0);
            for (int node = 0; node < 3; node++) {
                assertEquals(index, cluster.view(node, A).lastLogIndex());
                assertEquals(2, cluster.ledger(node, A).indices().size());
                assertEquals(3, cluster.ledger(node, B).indices().size());
            }
        }
    }

    private static int awaitLeaderExcept(FaultClusterHarness cluster, GroupId group, int excluded) {
        int[] selected = {-1};
        cluster.await("majority leader excluding " + excluded, group, () -> {
            selected[0] = -1;
            for (int index = 0; index < cluster.size(); index++) {
                if (index != excluded && cluster.view(index, group).role() == ReplicaRole.LEADER) {
                    selected[0] = index;
                }
            }
            return selected[0] >= 0;
        });
        return selected[0];
    }

    private static boolean nonemptyReplication(io.hyperraft.transport.peer.PeerMessage message) {
        return message.type() == MessageType.REPLICATION
                && !RaftPeerCodec.replication(message.payload()).entries().isEmpty();
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
