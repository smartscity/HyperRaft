package io.hyperraft.runtime.replica;

import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.ADVANCED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.DEFERRED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.IGNORED;
import static io.hyperraft.runtime.replica.LeaderReplicationSession.Acknowledgement.REWOUND;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives real window and quorum transitions with deterministic offer futures
 * and monotonic elapsed times. No sleeps or network timing are required.
 */
class AdaptivePublicationCreditTest {
    private static final long MS = 1_000_000L;
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId LEARNER = new NodeId("learner");
    private static final Duration HEARTBEAT = Duration.ofMillis(100);
    private static final GroupMembershipConfig OLD =
            new GroupMembershipConfig(Set.of(A, B, C), Set.of(LEARNER));
    private final AtomicReference<GroupMembership> membership =
            new AtomicReference<>(GroupMembership.bootstrap(OLD));
    private final PublicationCredit credit = PublicationCredit.select(HEARTBEAT, true, A, membership::get);
    @TempDir
    Path root;
    private FileLogStorage log;
    private LeaderReplicationSession session;

    @Test
    void fixedControlRetainsTheTrackedWindowAndOriginalDeadline() {
        start(1);
        var fixed = PublicationCredit.select(HEARTBEAT, false, A, membership::get);
        send(LEARNER, 1, 1, CompletableFuture.completedFuture(null));
        assertTrue(fixed.transmitting(session, 1, 1));
        assertFalse(credit.transmitting(session, 1, 1));
        fixed.acquire(0);
        fixed.qualified(1, MS);
        fixed.acquire(10 * MS);
        assertTrue(fixed.occupied(74 * MS - 1));
        assertFalse(fixed.occupied(74 * MS));
    }

    @Test
    void pendingFailedAndCancelledOffersCannotPaceOrInvalidateAnOtherwiseValidAck() {
        start(1);
        var delayed = new CompletableFuture<Void>();
        send(B, 1, 1, delayed);
        send(C, 2, 1, CompletableFuture.failedFuture(new IllegalStateException("not connected")));
        assertFalse(credit.transmitting(session, 1, 1));
        var retry = session.retry(B, 301 * MS);
        assertEquals(1, retry.id());
        var cancelled = new CompletableFuture<Void>();
        cancelled.cancel(false);
        credit.offered(retry, cancelled);
        delayed.complete(null);
        assertFalse(credit.transmitting(session, 1, 1), "the old offer cannot certify a retry");
        assertEquals(ADVANCED, session.acknowledge(success(B, 1, 1), 1));
        assertEquals(1, session.committableIndex(1, 0), "the original reply remains valid");
        assertFalse(credit.transmitting(session, 1, 1));
    }

    @Test
    void probeAndUnfinishedOfferNeverCountAsTailVotes() {
        start(1);
        var probe = session.next(B, 1, 0, List.of());
        credit.offered(session.track(B, 1, probe, 0), CompletableFuture.completedFuture(null));
        var pending = new CompletableFuture<Void>();
        send(C, 2, 1, pending);
        assertFalse(credit.transmitting(session, 1, 1));
        pending.complete(null);
        assertTrue(credit.transmitting(session, 1, 1));
        credit.acquire(0);
        assertFalse(credit.transmitting(session, 2, 1));
        assertFalse(credit.occupied(MS));
        assertEquals(0, session.progress(C).matchIndex());
    }

    @Test
    void aFailedPredecessorBlocksPacingUntilThePrefixIsProven() {
        start(2);
        send(B, 1, 1, CompletableFuture.failedFuture(new IllegalStateException("full")));
        send(B, 2, 2, CompletableFuture.completedFuture(null));
        assertFalse(credit.transmitting(session, 1, 2));
        var retry = session.retry(B, 301 * MS);
        assertEquals(1, retry.id());
        credit.offered(retry, CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 2));
        assertEquals(0, session.committableIndex(1, 0));
        assertEquals(ADVANCED, session.acknowledge(success(B, 1, 1), 1));
        assertTrue(credit.transmitting(session, 1, 2));
        session.snapshotInstalled(B, 1);
        assertFalse(credit.transmitting(session, 1, 2));
        assertEquals(IGNORED, session.acknowledge(success(B, 2, 2), 1));
    }

    @Test
    void aLaterOfferCannotMoveTheExactPrefixOrExtendItsDeadline() {
        start(2);
        var prefix = session.next(B, 1, 0, List.of(entry(1), entry(2)));
        credit.offered(session.track(B, 1, prefix, 0), CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 2));
        credit.acquire(0);

        var suffix = session.next(B, 1, 0, List.of(entry(3)));
        var delayed = new CompletableFuture<Void>();
        credit.offered(session.track(B, 2, suffix, 60 * MS), delayed);
        assertFalse(session.readyForAppend(B, 60 * MS));
        assertFalse(session.offeredThrough(B, 1, 1), "an interior entry is not a request boundary");
        assertFalse(session.offeredThrough(B, 2, 2));
        assertFalse(session.offeredThrough(B, 1, 3));
        assertTrue(credit.transmitting(session, 1, 2));
        delayed.completeExceptionally(new IllegalStateException("full"));
        assertTrue(session.offeredThrough(B, 1, 2));
        assertFalse(session.offeredThrough(B, 1, 3));
        credit.acquire(60 * MS);
        assertTrue(credit.occupied(64 * MS - 1));
        assertFalse(credit.occupied(64 * MS));
        assertEquals(0, session.committableIndex(1, 0));
    }

    @Test
    void aSuccessorAckRetiresBothOffersButWaitsForItsOwnDurability() {
        start(1);
        send(B, 1, 1, CompletableFuture.completedFuture(null));
        var suffix = session.next(B, 1, 0, List.of(entry(2)));
        credit.offered(session.track(B, 2, suffix, 0), CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 1));
        assertTrue(session.offeredThrough(B, 1, 2));
        assertEquals(DEFERRED, session.acknowledge(success(B, 2, 2), 1));
        assertFalse(credit.transmitting(session, 1, 1));
        assertEquals(IGNORED, session.acknowledge(success(B, 1, 1), 1));
        assertFalse(session.readyForAppend(B, 0));
        assertFalse(session.promoteDurable(1));
        assertEquals(0, session.progress(B).matchIndex());
        assertEquals(0, session.committableIndex(1, 0));
        log.append(entry(2));
        assertTrue(session.promoteDurable(1));
        assertEquals(2, session.progress(B).matchIndex());
        assertEquals(2, session.committableIndex(1, 0));
        assertTrue(session.readyForAppend(B, 0));
    }

    @Test
    void jointMembershipRequiresBothProspectiveMajoritiesAndRechecksAfterConflict() {
        var next = new GroupMembershipConfig(Set.of(A, C, D), Set.of(LEARNER));
        membership.set(new GroupMembership(new JointMembership(OLD, next), 0));
        start(1);
        send(B, 1, 1, CompletableFuture.completedFuture(null));
        send(LEARNER, 2, 1, CompletableFuture.completedFuture(null));
        assertFalse(credit.transmitting(session, 1, 1));
        send(D, 3, 1, CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 1));
        assertEquals(ADVANCED, session.acknowledge(success(B, 1, 1), 1));
        assertEquals(0, session.committableIndex(1, 0));
        assertTrue(credit.transmitting(session, 1, 1));
        assertEquals(REWOUND, session.acknowledge(
                new PeerRequest<>(D, 3, new ReplicationResult(1, false, 0, 1)), 1));
        assertFalse(credit.transmitting(session, 1, 1));
        assertEquals(IGNORED, session.acknowledge(success(D, 3, 1), 1));
        assertEquals(0, log.commitIndex());
    }

    @Test
    void onlyAnOnTimeTailQuorumTrainsTheNextDeadline() {
        completeFastBlock();
        log.append(List.of(entry(5), entry(6)));
        send(B, 5, 5, CompletableFuture.completedFuture(null));
        send(B, 6, 6, CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 6));
        credit.acquire(10 * MS);
        assertEquals(ADVANCED, session.acknowledge(success(B, 5, 5), 1));
        credit.qualified(session.committableIndex(1, 4), 11 * MS);
        assertFalse(credit.occupied(12 * MS));
        assertEquals(56 * MS, credit.budgetNanos(), "the earlier prefix is not a tail sample");
        assertTrue(credit.transmitting(session, 1, 6));
        credit.acquire(20 * MS);
        assertEquals(IGNORED, session.acknowledge(success(B, 5, 5), 1));
        credit.acquire(70 * MS);
        assertTrue(credit.occupied(76 * MS - 1));
        assertFalse(credit.occupied(76 * MS));
        assertEquals(64 * MS, credit.budgetNanos());
        assertEquals(ADVANCED, session.acknowledge(success(B, 6, 6), 1));
        credit.qualified(session.committableIndex(1, 5), 80 * MS);
        assertEquals(64 * MS, credit.budgetNanos());
        assertEquals(6, session.committableIndex(1, 0));
        assertEquals(0, log.commitIndex(), "pacing neither votes nor publishes");
    }

    @Test
    void slowSamplesRestoreHeadroomWithoutExceedingTheHeartbeat() {
        completeFastBlock();
        log.append(entry(5));
        send(B, 5, 5, CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 5));
        credit.acquire(10 * MS);
        assertEquals(ADVANCED, session.acknowledge(success(B, 5, 5), 1));
        credit.qualified(5, 55 * MS);
        assertEquals(64 * MS, credit.budgetNanos());
    }

    @Test
    void peakSurvivesFasterResponsesAndIncompleteBlocksAreForgottenOnReset() {
        var budget = new AckWaitBudget(64 * MS);
        budget.observe(30 * MS);
        for (int i = 0; i < 3; i++) {
            budget.observe(MS);
        }
        assertEquals(60 * MS, budget.nanos());
        budget.observe(MS);
        budget.reset();
        for (int i = 0; i < 3; i++) {
            budget.observe(MS);
        }
        assertEquals(64 * MS, budget.nanos());
        for (int i = 0; i < 100; i++) {
            budget.observe(MS);
        }
        assertEquals(8 * MS, budget.nanos());
    }

    @Test
    void membershipAndLeadershipLossDiscardTheLearnedIntervalAndUnsettledCredit() {
        completeFastBlock();
        log.append(entry(5));
        send(B, 5, 5, CompletableFuture.completedFuture(null));
        assertTrue(credit.transmitting(session, 1, 5));
        credit.acquire(10 * MS);
        membership.set(GroupMembership.bootstrap(new GroupMembershipConfig(Set.of(A, C, D), Set.of(B))));
        session.reconfigure();
        assertFalse(credit.transmitting(session, 1, 5));
        assertFalse(credit.occupied(11 * MS));
        assertEquals(64 * MS, credit.budgetNanos());
        credit.reset();
        session.stop();
        session.start();
        assertFalse(credit.transmitting(session, 2, 5));
        assertEquals(IGNORED, session.acknowledge(success(B, 5, 5), 2));
        assertEquals(0, session.committableIndex(2, 0));
    }

    private void completeFastBlock() {
        start(0);
        var shortCredit = PublicationCredit.select(Duration.ofMillis(4), true, A, membership::get);
        for (int index = 1; index <= 4; index++) {
            log.append(entry(index));
            send(B, index, index, CompletableFuture.completedFuture(null));
            assertTrue(shortCredit.transmitting(session, 1, index));
            assertTrue(credit.transmitting(session, 1, index));
            long now = 2L * index * MS;
            shortCredit.acquire(now);
            credit.acquire(now);
            assertEquals(ADVANCED, session.acknowledge(success(B, index, index), 1));
            long qualified = session.committableIndex(1, index - 1);
            assertEquals(index, qualified);
            shortCredit.qualified(qualified, now + MS);
            credit.qualified(qualified, now + MS);
            assertEquals(4 * MS, shortCredit.budgetNanos());
            assertEquals((index == 4 ? 56 : 64) * MS, credit.budgetNanos());
            assertFalse(credit.occupied(now + MS));
        }
    }

    private void start(int count) {
        log = new FileLogStorage(root, A, new GroupId("adaptive"));
        session = new LeaderReplicationSession(new LeaderReplication(A, membership::get, log),
                new ElectionConfig(Duration.ofSeconds(1), Duration.ofSeconds(2), HEARTBEAT));
        session.configure(new ReplicationWindowSettings(2, 96 * 1024));
        session.start();
        for (int index = 1; index <= count; index++) {
            log.append(entry(index));
        }
    }

    private static LogEntry entry(long index) {
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    private void send(NodeId peer, long id, long index, CompletableFuture<Void> offer) {
        var request = session.next(peer, 1, 0, List.of(log.entry(index).orElseThrow()));
        credit.offered(session.track(peer, id, request, 0), offer);
    }

    private static PeerRequest<ReplicationResult> success(NodeId peer, long id, long index) {
        return new PeerRequest<>(peer, id, new ReplicationResult(1, true, index, 0));
    }
}
