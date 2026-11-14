package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(20)
class ReplicaDispatcherTest {
    @Test
    void realElectionAppendReadAndTransferProgressOnlyFromReadyOrDue(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root)) {
            var replica = fixture.add(true);
            var wakeups = new AtomicInteger();
            try (var dispatcher = new ReplicaDispatcher(List.of(replica))) {
                dispatcher.open(wakeups::incrementAndGet);
                drive(dispatcher, () -> replica.role() == ReplicaRole.LEADER
                        && fixture.logs.getFirst().commitIndex() > 0);
                var write = replica.append(new byte[] {1});
                drive(dispatcher, write::isDone);
                assertFalse(write.isCompletedExceptionally());
                long index = write.join().index();
                drive(dispatcher, () -> fixture.logs.getFirst().commitIndex() >= index);
                var read = replica.readIndex(System.nanoTime() + TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, read::isDone);
                assertEquals(index, read.join());
                CompletableFuture<LeadershipConfirmation> confirmation = replica.transfers().confirm(
                        UUID.randomUUID(), 0, null, null, TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, confirmation::isDone);
                assertFalse(confirmation.isCompletedExceptionally(),
                        "typed ingress and its ReadIndex completion both need readiness");
                assertTrue(wakeups.get() >= 5);
                dispatcher.close();
                dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
                assertEquals(0, dispatcher.doWork(1, Long.MAX_VALUE));
                assertThrows(IllegalStateException.class, () -> dispatcher.open(() -> {}));
                assertThrows(IllegalStateException.class, () -> dispatcher.start(fixture.io.executor()));
            }
        }
    }

    @Test
    void governedPrepareStartCompletionInspectAndRetireUseTheReadyPath(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root)) {
            UUID authority = UUID.randomUUID();
            var replica = fixture.add(true, authority);
            try (var dispatcher = new ReplicaDispatcher(List.of(replica))) {
                dispatcher.open(() -> {});
                drive(dispatcher, () -> replica.role() == ReplicaRole.LEADER
                        && fixture.logs.getFirst().commitIndex() > 0);
                var current = replica.queryMembership();
                var intent = new io.hyperraft.core.governance.AdminStepIntent(authority,
                        UUID.randomUUID(), UUID.randomUUID(), new io.hyperraft.core.identity.ClusterId("schedule"),
                        replica.view().groupId(), replica.view().nodeId(), replica.stateSample().incarnation(),
                        new io.hyperraft.core.governance.AdminStepVersions.Membership(
                                replica.view().currentTerm(), current.configurationLogIndex(),
                                io.hyperraft.core.membership.model.MembershipDigest.of(current), null),
                        new io.hyperraft.core.governance.AdminStepInput.Membership(
                                io.hyperraft.core.governance.AdminStepInput.Change.REMOVE_LEARNER,
                                new io.hyperraft.core.identity.NodeId("learner"), null, false));
                var prepared = replica.governance().prepare(intent, TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, prepared::isDone);
                var ticket = prepared.join();
                var started = replica.governance().start(ticket, UUID.randomUUID(), TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, started::isDone);
                assertFalse(started.isCompletedExceptionally());
                drive(dispatcher, () -> !replica.queryMembership().configuration().learners()
                        .contains(new io.hyperraft.core.identity.NodeId("learner")));
                var inspected = replica.governance().inspect(ticket, UUID.randomUUID(), TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, inspected::isDone);
                assertEquals(io.hyperraft.core.governance.AdminStepObservation.EffectState.COMPLETED,
                        inspected.join().effectState());
                var retired = replica.governance().retire(ticket, UUID.randomUUID(), UUID.randomUUID(),
                        TimeUnit.SECONDS.toNanos(2));
                drive(dispatcher, retired::isDone);
                assertFalse(retired.isCompletedExceptionally());
            }
        }
    }

    @Test
    void openThenDynamicAddAndRemoveKeepTheActualIngressBinding(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root);
                var dispatcher = new ReplicaDispatcher(List.of())) {
            dispatcher.open(() -> {});
            var replica = fixture.add(false);
            dispatcher.add(replica);
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertTrue(dispatcher.nextDeadlineNanos(System.nanoTime()) > System.nanoTime());
            var queued = replica.append(new byte[] {2});
            long now = System.nanoTime();
            assertEquals(now, dispatcher.nextDeadlineNanos(now));
            dispatcher.remove(replica);
            assertEquals(Long.MAX_VALUE, dispatcher.nextDeadlineNanos(now));
            dispatcher.doWork(16, Long.MAX_VALUE);
            assertFalse(queued.isDone(), "detaching does not execute or silently complete accepted work");
            replica.stopAndDrain().toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertTrue(queued.isCompletedExceptionally());
        }
    }

    @Test
    void legacyCloseBeforeStartAndRestartRequireTheOldOwnersActualExit(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root);
                var worker = Executors.newSingleThreadExecutor()) {
            var replica = fixture.add(false);
            var dispatcher = new ReplicaDispatcher(List.of(replica));
            dispatcher.close();
            var entered = new CountDownLatch(1);
            var reference = new AtomicReference<Thread>();
            var gate = new CountDownLatch(1);
            worker.submit(() -> {
                reference.set(Thread.currentThread());
                entered.countDown();
                await(gate);
            });
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            dispatcher.start(worker);
            var oldExit = dispatcher.termination();
            dispatcher.close();
            assertFalse(oldExit.toCompletableFuture().isDone(), "accepted queued task has not exited");
            assertThrows(IllegalStateException.class, () -> dispatcher.start(worker));
            assertTrue(oldExit.toCompletableFuture().cancel(false));
            assertFalse(dispatcher.termination().toCompletableFuture().isDone(), "derived cancel is not proof");
            gate.countDown();
            dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
            dispatcher.start(worker);
            assertFalse(dispatcher.termination().toCompletableFuture().isDone());
            dispatcher.close();
            dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertFalse(dispatcher.onOwnerThread());
        }
    }

    @Test
    void closeAndDetachDoNotAcquireTheProtocolOwnerMonitor(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root);
                var worker = Executors.newSingleThreadExecutor()) {
            var replica = fixture.add(false);
            var dispatcher = new ReplicaDispatcher(List.of(replica));
            dispatcher.open(() -> {});
            var thread = new AtomicReference<Thread>();
            var agent = ReplicaDispatchFixture.agent(replica);
            java.util.concurrent.Future<?> work;
            synchronized (agent) {
                work = worker.submit(() -> {
                    thread.set(Thread.currentThread());
                    dispatcher.doWork(1, Long.MAX_VALUE);
                });
                waitFor(() -> thread.get() != null && thread.get().getState() == Thread.State.BLOCKED);
                dispatcher.close();
                assertFalse(dispatcher.termination().toCompletableFuture().isDone());
            }
            work.get(2, TimeUnit.SECONDS);
            dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void rejectedLegacySubmissionHasARealNoTaskProofAndCanRetry() throws Exception {
        var rejected = Executors.newSingleThreadExecutor();
        rejected.shutdown();
        try (var dispatcher = new ReplicaDispatcher(List.of());
                var worker = Executors.newSingleThreadExecutor()) {
            assertThrows(RejectedExecutionException.class, () -> dispatcher.start(rejected));
            assertTrue(dispatcher.termination().toCompletableFuture().isDone());
            dispatcher.start(worker);
            dispatcher.close();
            dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void throwingWakeCallbackCannotPreventTheNoTaskExitProof() throws Exception {
        var failure = new IllegalStateException("wake failed");
        try (var dispatcher = new ReplicaDispatcher(List.of())) {
            dispatcher.open(() -> { throw failure; });
            assertSame(failure, assertThrows(IllegalStateException.class, dispatcher::close));
            dispatcher.termination().toCompletableFuture().get(2, TimeUnit.SECONDS);
            assertEquals(0, dispatcher.doWork(1, Long.MAX_VALUE));
        }
    }

    private static void drive(ReplicaDispatcher dispatcher, BooleanSupplier done) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!done.getAsBoolean() && System.nanoTime() < limit) {
            long now = System.nanoTime();
            long next = dispatcher.nextDeadlineNanos(now);
            if (next <= now) {
                dispatcher.doWork(16, now + TimeUnit.MILLISECONDS.toNanos(10));
            } else {
                LockSupport.parkNanos(Math.min(100_000, next - now));
            }
        }
        assertTrue(done.getAsBoolean(), "ready/deadline driven path did not complete");
    }

    private static void waitFor(BooleanSupplier condition) {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (!condition.getAsBoolean() && System.nanoTime() < limit) {
            LockSupport.parkNanos(100_000);
        }
        assertTrue(condition.getAsBoolean());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }
}
