package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives CW37 through the actual replica admissions. Only the parked action
 * is substituted so an expired watchdog cannot impersonate notification.
 */
@Timeout(15)
final class FollowerReadinessTest {
    @TempDir
    Path root;

    @Test
    void inboundAfterRegistrationWakesTheWorkerWithoutRunningProtocolOnSender() throws Exception {
        try (var fixture = open("peer"); var executor = Executors.newSingleThreadExecutor()) {
            var roster = List.of(fixture.replica);
            var events = new CompletionBatch();
            var armed = new CountDownLatch(1);
            var policy = new ReplicaIdlePolicy(() -> roster, true, nanos -> {
                armed.countDown();
                while (!events.ready() && !Thread.currentThread().isInterrupted()) {
                    LockSupport.park(events);
                }
            });
            var task = executor.submit(() -> {
                events.beginPass();
                events.finishPass(policy, roster, ReplicaTurn.IDLE);
                return events.ready();
            });
            try {
                assertTrue(armed.await(3, TimeUnit.SECONDS));
                assertEquals(PeerAdmission.ACCEPTED, fixture.replica.onPeerMessage(heartbeat()));
                assertTrue(task.get(3, TimeUnit.SECONDS));
                assertEquals(0, fixture.log.commitIndex());
                assertFalse(fixture.replica.armFollower(events, System.nanoTime()));
            } finally {
                task.cancel(true);
            }
        }
    }

    @Test
    void quietSiblingNeverExtendsALeaderPauseAndAnElectionVetoesSleep() throws Exception {
        try (var quiet = open("quiet"); var leader = new Fixture(root.resolve("leader"), 2, LogIoObserver.DISABLED)) {
            leader.electAndCommitNoOp();
            var group = List.of(quiet.replica, leader.replica);
            var duration = new AtomicLong();
            var idle = new ReplicaIdlePolicy(() -> group, true, duration::set);
            var events = new CompletionBatch();
            assertFalse(quiet.replica.armFollower(events, Long.MAX_VALUE));
            events.finishPass(idle, group, ReplicaTurn.IDLE);
            assertEquals(200_000, duration.get());
            assertEquals(PeerAdmission.ACCEPTED, quiet.replica.onPeerMessage(heartbeat()));
            assertTrue(events.ready());
        }
    }

    @Test
    void localAppendWakesFollowerEvenBelowBatchLimitAndStopSettlesIt() {
        try (var fixture = open("partial")) {
            var events = new CompletionBatch();
            assertTrue(fixture.replica.armFollower(events, System.nanoTime()));
            var append = fixture.replica.append(new byte[] {1});
            assertTrue(events.ready());
            assertFalse(fixture.replica.armFollower(events, System.nanoTime()));
            fixture.replica.stopAndDrain().toCompletableFuture().join();
            assertTrue(append.isCompletedExceptionally());
            assertFalse(fixture.replica.armFollower(events, System.nanoTime()));
        }
    }

    @Test
    void transferBeforeAndAfterRegistrationRemainsObservable() {
        try (var fixture = open("transfer")) {
            var events = new CompletionBatch();
            assertTrue(fixture.replica.armFollower(events, System.nanoTime()));
            var command = fixture.replica.transfers().confirm(
                    UUID.randomUUID(), 0, null, null, TimeUnit.SECONDS.toNanos(1));
            assertTrue(events.ready());
            events.beginPass();
            assertFalse(fixture.replica.armFollower(events, System.nanoTime()));
            fixture.replica.stopAndDrain().toCompletableFuture().join();
            assertTrue(command.isCompletedExceptionally());
        }
    }

    @Test
    void rosterReplacementVetoesArmedWait() {
        try (var fixture = open("roster")) {
            var events = new CompletionBatch();
            var idle = new ReplicaIdlePolicy(List::of, true, ignored -> fail("stale roster"));
            events.finishPass(idle, List.of(fixture.replica), ReplicaTurn.IDLE);
        }
    }

    private Fixture open(String name) {
        return new Fixture(root.resolve(name));
    }

    private static PeerMessage heartbeat() {
        var node = new NodeId("b");
        var replication = new Replication(1, node, 0, 0, 0, List.of());
        return new PeerMessage(MessageType.REPLICATION, 42, new ClusterId("cluster"),
                new GroupId("group"), node, RaftPeerCodec.encode(replication));
    }
}
