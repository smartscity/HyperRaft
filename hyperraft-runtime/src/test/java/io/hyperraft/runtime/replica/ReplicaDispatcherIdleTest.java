package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Drives real replica turns with deferred I/O. The injected park action
 * distinguishes a signal from a successful wake by a short timeout.
 */
@Timeout(15)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class ReplicaDispatcherIdleTest {
    @TempDir
    Path root;

    @Test
    void onlyAnEntireRosterOfWaitingFollowersUsesTheLongerPause() {
        try (var first = open("first"); var second = open("second")) {
            var both = List.of(first.replica, second.replica);
            var delay = new AtomicLong();
            var adaptive = new ReplicaIdlePolicy(() -> both, true, delay::set);
            adaptive.afterProgress(both);
            assertEquals(0, delay.get());
            adaptive.pause(List.of());
            assertEquals(200_000, delay.get());
            submitFollower(first);
            adaptive.pause(both);
            assertEquals(200_000, delay.get());
            delay.set(0);
            adaptive.afterProgress(both);
            assertEquals(0, delay.get(), "mixed roster may still advance");
            submitFollower(second);
            adaptive.afterProgress(both);
            assertEquals(1_000_000, delay.get());
            delay.set(0);
            adaptive.pause(both);
            assertEquals(1_000_000, delay.get());
            var fixed = new ReplicaIdlePolicy(() -> both, false, delay::set);
            fixed.pause(both);
            assertEquals(200_000, delay.get());
            first.executor.completeNext();
            delay.set(0);
            adaptive.afterProgress(both);
            assertEquals(0, delay.get(), "a completed operation vetoes any pause");
            assertFalse(first.replica.awaitingFollowerStorage());
            delay.set(0);
            adaptive.pause(both);
            assertEquals(200_000, delay.get());
            first.replica.step();
            second.stepWithIo();
            assertEquals(1, first.log.commitIndex());
            assertEquals(1, second.log.commitIndex());
        }
    }

    @Test
    void leaderStorageDoesNotRelaxHeartbeatOrReadPolling() throws Exception {
        try (var leader = open("leader")) {
            leader.electAndCommitNoOp();
            var append = leader.replica.append(new byte[] {2});
            leader.replica.step();
            assertFalse(append.isDone());
            assertFalse(leader.replica.awaitingFollowerStorage());
            leader.stepWithIo();
            assertEquals(2, append.get(2, TimeUnit.SECONDS).index());
        }
    }

    @Test
    void completionBeforeOrDuringParkWakesOnlyTheSubmittingWorker() throws Exception {
        try (var follower = open("completion"); var executor = Executors.newSingleThreadExecutor()) {
            var pass = List.of(follower.replica);
            var armed = new CountDownLatch(1);
            var policy = new ReplicaIdlePolicy(() -> pass, true, nanos -> {
                assertEquals(1_000_000, nanos);
                armed.countDown();
                do {
                    LockSupport.park(follower);
                } while (!Thread.currentThread().isInterrupted() && follower.replica.awaitingFollowerStorage());
            });
            var task = executor.submit(() -> {
                submitFollower(follower);
                policy.pause(pass);
                follower.replica.step();
                return follower.replica.view().commitIndex();
            });
            try {
                assertTrue(armed.await(3, TimeUnit.SECONDS));
                assertFalse(follower.replica.awaitingFollowerStorage(), "another worker has no completion permit");
                follower.executor.completeNext();
                assertEquals(1L, task.get(3, TimeUnit.SECONDS));
            } finally {
                task.cancel(true);
            }
        }
    }

    @Test
    void staleRosterCannotParkAndAChangeAfterArmingWakesTheOwner() throws Exception {
        try (var follower = open("roster"); var executor = Executors.newSingleThreadExecutor()) {
            var pass = List.of(follower.replica);
            var roster = new AtomicReference<List<ReplicaRuntime>>(List.of());
            var armed = new CountDownLatch(1);
            var policy = new ReplicaIdlePolicy(roster::get, true, nanos -> {
                assertSame(pass, roster.get());
                armed.countDown();
                do {
                    LockSupport.park(roster);
                } while (!Thread.currentThread().isInterrupted() && roster.get() == pass);
            });
            var task = executor.submit(() -> {
                submitFollower(follower);
                policy.pause(pass);
                roster.set(pass);
                policy.pause(pass);
                return !Thread.currentThread().isInterrupted();
            });
            try {
                assertTrue(armed.await(3, TimeUnit.SECONDS));
                roster.set(List.of());
                policy.rosterChanged();
                assertTrue(task.get(3, TimeUnit.SECONDS));
            } finally {
                task.cancel(true);
            }
            var drain = follower.replica.stopAndDrain().toCompletableFuture();
            assertFalse(drain.isDone());
            follower.executor.completeNext();
            drain.get(3, TimeUnit.SECONDS);
            assertFalse(follower.replica.running());
        }
    }

    @Test
    void followerCompletionCanRearmOnlyAfterAQuietPass() {
        try (var follower = open("drained")) {
            var roster = List.of(follower.replica);
            var delay = new AtomicLong();
            var policy = new ReplicaIdlePolicy(() -> roster, true, delay::set);
            var events = new CompletionBatch();
            submitFollower(follower);
            follower.executor.completeNext();
            events.beginPass();
            var turn = follower.replica.stepTurn();
            assertEquals(ReplicaTurn.FOLLOWER_DRAINED, turn);
            assertEquals(turn, turn.merge(ReplicaTurn.IDLE));
            assertEquals(turn, ReplicaTurn.IDLE.merge(turn));
            events.finishPass(policy, roster, turn.merge(ReplicaTurn.ACTIVE));
            assertEquals(0, delay.get(), "a runnable sibling vetoes a wait");
            events.finishPass(policy, roster, turn);
            assertTrue(delay.get() > 0 && delay.get() <= 1_000_000);
            delay.set(0);
            events.signal();
            events.finishPass(policy, roster, turn);
            assertEquals(0, delay.get());
            events.beginPass();
            follower.replica.append(new byte[] {2});
            events.finishPass(policy, roster, turn);
            assertEquals(0, delay.get(), "admission must veto even a short poll");
        }
    }

    private Fixture open(String directory) {
        return new Fixture(root.resolve(directory), 2, LogIoObserver.DISABLED);
    }

    /**
     * First holds a higher-term vote record, then the follower publication.
     * Only the second operation may rely on the longer bounded wait.
     */
    private static void submitFollower(Fixture fixture) {
        var leader = new NodeId("b");
        var request = new Replication(1, leader, 0, 0, 1, List.of(new LogEntry(1, 1, new byte[] {1})));
        var message = new PeerMessage(MessageType.REPLICATION, 42, new ClusterId("cluster"),
                new GroupId("group"), leader, RaftPeerCodec.encode(request));
        assertEquals(PeerAdmission.ACCEPTED, fixture.replica.onPeerMessage(message));
        fixture.replica.step();
        assertFalse(fixture.replica.awaitingFollowerStorage());
        fixture.stepWithIo();
        assertTrue(fixture.replica.awaitingFollowerStorage());
        assertFalse(fixture.replica.step());
    }
}
