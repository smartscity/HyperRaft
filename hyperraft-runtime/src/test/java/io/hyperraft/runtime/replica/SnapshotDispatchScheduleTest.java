package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises Snapshot retry eligibility through a recovered Replica and the real dispatcher.
 */
@Timeout(20)
class SnapshotDispatchScheduleTest {
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId LEARNER = new NodeId("learner");
    private static final GroupId GROUP = new GroupId("snapshot-schedule");

    @Test
    void persistentPublicationRejectionDoesNotResendOnEveryReadyTurn(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, true)) {
            fixture.electAndAppend();
            fixture.compact();
            fixture.drive(() -> fixture.snapshotAttempts.get() > 0);
            int sent = fixture.snapshotAttempts.get();
            long now = System.nanoTime();
            assertTrue(fixture.snapshots().nextDeadlineNanos(now) > now);

            for (int i = 0; i < 100; i++) {
                fixture.dispatcher.doWork(16, Long.MAX_VALUE);
            }

            assertEquals(sent, fixture.snapshotAttempts.get(),
                    "a synchronous failedFuture must not recursively wake and retransmit");
            now = System.nanoTime();
            assertTrue(fixture.dispatcher.nextDeadlineNanos(now) > now,
                    "after consuming failure readiness, the owner waits for a real due time");
            fixture.drive(() -> fixture.snapshotAttempts.get() > sent);
            assertTrue(fixture.replica.running(), "bounded retry preserves the live term/session");
        }
    }

    @Test
    void expiredAppendFlightCannotKeepASnapshotOwnedPeerContinuouslyDue(@TempDir Path root) throws Exception {
        try (var fixture = new Fixture(root, false)) {
            fixture.electAndAppend();
            LeaderReplicationSession session = fixture.session();
            long appendDeadline = session.retryDeadlineNanos(peer -> true);
            assertTrue(appendDeadline < Long.MAX_VALUE, "the learner must own an actual Append flight");
            fixture.compact();
            assertTrue(session.needsSnapshot(LEARNER));
            long delay = appendDeadline - System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1);
            if (delay > 0) {
                LockSupport.parkNanos(delay);
            }
            assertTrue(session.retryDeadlineNanos(peer -> true) <= System.nanoTime());
            // Isolate the pre-selection state from an unrelated overdue heartbeat.
            // This is the same owner transition used by an actual heartbeat turn.
            session.heartbeatSent(System.nanoTime());
            assertEquals(session.heartbeatDeadlineNanos(), fixture.leader().nextDeadlineNanos(),
                    "even before Snapshot selection, its stale Append timer is ineligible");

            fixture.drive(() -> fixture.snapshotAttempts.get() > 0);
            for (int i = 0; i < 100; i++) {
                fixture.dispatcher.doWork(16, Long.MAX_VALUE);
            }

            assertTrue(session.hasInflight(LEARNER), "the timer filter must not discard accepted flight ownership");
            assertTrue(session.retryDeadlineNanos(peer -> true) <= System.nanoTime());
            long now = System.nanoTime();
            assertTrue(fixture.snapshots().nextDeadlineNanos(now) > now);
            assertTrue(fixture.dispatcher.nextDeadlineNanos(now) > now,
                    "WAITING Snapshot excludes the old expired Append timer");
            assertEquals(1, fixture.snapshotAttempts.get());
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final ManagedExecutor io = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("snapshot-schedule-io", 2, 64, ShutdownPolicy.DRAIN));
        private final ManagedExecutor state = BoundedExecutorFactory.INSTANCE.create(
                new ExecutorSpec("snapshot-schedule-state", 1, 64, ShutdownPolicy.DRAIN));
        private final GroupMembership membership = GroupMembership.bootstrap(
                new GroupMembershipConfig(Set.of(LOCAL), Set.of(LEARNER)));
        private final AtomicInteger snapshotAttempts = new AtomicInteger();
        private final FileLogStorage log;
        private final FileSnapshotStorage snapshotStorage;
        private final ApplyCoordinator apply;
        private final ReplicaRuntime replica;
        private final ReplicaDispatcher dispatcher;

        private Fixture(Path root, boolean rejectSnapshots) {
            log = new FileLogStorage(root, LOCAL, GROUP);
            snapshotStorage = new FileSnapshotStorage(root, LOCAL, GROUP);
            apply = new ApplyCoordinator(Map.of(GROUP, log), Map.of(GROUP, entry -> {}), 1);
            var transport = new PeerTransport() {
                @Override
                public void start(PeerInbound inbound, Executor executor) {}

                @Override
                public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                    if (message.type() == MessageType.INSTALL_SNAPSHOT) {
                        snapshotAttempts.incrementAndGet();
                        if (rejectSnapshots) {
                            return CompletableFuture.failedFuture(new IllegalStateException("outbound full"));
                        }
                    }
                    return CompletableFuture.completedFuture(null);
                }

                @Override
                public void close() {}
            };
            replica = new ReplicaRuntime(new ClusterId("schedule"), GROUP, LOCAL, membership,
                    Map.of(LOCAL, new Endpoint("localhost", 19201), LEARNER, new Endpoint("localhost", 19202)),
                    new ElectionConfig(Duration.ofMillis(1100), Duration.ofMillis(1200), Duration.ofSeconds(1)),
                    new FileElectionMetadataStorage(root, LOCAL, GROUP), log, transport, apply,
                    ReadSettings.defaults(), snapshotStorage, null);
            apply.start(state.executor());
            replica.start(io.executor());
            dispatcher = new ReplicaDispatcher(List.of(replica));
            dispatcher.open(() -> {});
        }

        private void electAndAppend() {
            drive(() -> replica.role() == ReplicaRole.LEADER && log.commitIndex() > 0);
            var write = replica.append(new byte[] {7});
            drive(write::isDone);
            long index = write.join().index();
            drive(() -> log.commitIndex() >= index && apply.view(GROUP).appliedIndex() >= index);
        }

        private void compact() {
            long index = log.commitIndex();
            long term = log.term(index);
            snapshotStorage.save(index, term, out -> out.write(7), membership);
            replica.snapshotBaseline(membership, index);
            log.compactPrefix(index, term);
        }

        private LeaderReplicationFlow leader() throws Exception {
            Object protocol = field(ReplicaDispatchFixture.agent(replica), "protocol");
            return (LeaderReplicationFlow) field(protocol, "leader");
        }

        private LeaderReplicationSession session() throws Exception {
            return (LeaderReplicationSession) field(leader(), "session");
        }

        private LeaderSnapshotFlow snapshots() throws Exception {
            return (LeaderSnapshotFlow) field(leader(), "snapshots");
        }

        private void drive(BooleanSupplier done) {
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
            while (!done.getAsBoolean() && System.nanoTime() < limit) {
                long now = System.nanoTime();
                long due = dispatcher.nextDeadlineNanos(now);
                if (due <= now) {
                    dispatcher.doWork(16, now + TimeUnit.MILLISECONDS.toNanos(10));
                } else {
                    LockSupport.parkNanos(Math.min(100_000, due - now));
                }
            }
            assertTrue(done.getAsBoolean(), "ready/deadline driven Snapshot path did not complete");
        }

        @Override
        public void close() throws Exception {
            dispatcher.close();
            replica.stopAndDrain().toCompletableFuture().get(5, TimeUnit.SECONDS);
            apply.close();
            state.close();
            io.close();
            log.close();
        }
    }

    private static Object field(Object owner, String name) throws Exception {
        var field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
