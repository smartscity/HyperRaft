package io.hyperraft.server;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.peer.DrivenPeerTransport;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.PeerTransportDuty;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
class ProtocolShardTest {
    @Test
    void serverSelectsOneDrivenTaskAndKeepsExecutionAndStorageProofsSeparate() {
        var transport = new ControlledTransport();
        var replicas = new HostedReplicas(Map.of());
        var peers = new PeerService(new ClusterId("cluster"), replicas, transport);
        var executor = new QueuedExecutor();
        peers.start(executor);
        assertEquals(1, executor.submissions);
        assertEquals(1, transport.opens);
        assertEquals(0, transport.legacyStarts);
        assertTrue(peers.running());
        assertEquals(PeerAdmission.REJECTED, transport.inbound.admit(message()));
        peers.close();
        assertTrue(peers.executionTerminated());
        assertFalse(peers.storageDrained(), "execution exit alone cannot retire Replica storage");
        assertEquals(PeerAdmission.STOPPED, transport.inbound.admit(message()));
        executor.runQueued();
        assertEquals(0, transport.duty.polls.get(), "a stopped queued task must never enter native duty");
        peers.finishShutdown();
        assertTrue(peers.storageDrained());
        assertFalse(peers.running());
    }

    @Test
    void closeWaitsForActualPollExitBeforeClosingNativeHandles() throws Exception {
        var transport = new ControlledTransport();
        var dispatcher = new ReplicaDispatcher(List.of());
        var shard = new ProtocolShard(transport, dispatcher, () -> fail("unexpected retirement"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        transport.duty.onPoll = () -> {
            entered.countDown();
            await(release);
        };
        try (var resources = resources("held-poll")) {
            shard.start(ignored -> PeerAdmission.ACCEPTED, resources.executor());
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            var closing = resources.executor().submit(shard::close);
            awaitStopped(shard);
            assertFalse(closing.isDone());
            assertFalse(shard.terminated());
            assertFalse(transport.closed);
            release.countDown();
            closing.get(3, TimeUnit.SECONDS);
            assertTrue(shard.terminated());
            assertTrue(transport.closed);
            assertEquals(0, transport.duty.drains.get(), "stop must not begin a later duty phase");
        } finally {
            release.countDown();
            shard.close();
        }
    }

    @Test
    void dutiesShareOneOwnerAndPreserveInputOutputBounds() throws Exception {
        var transport = new ControlledTransport();
        var shard = new ProtocolShard(transport, new ReplicaDispatcher(List.of()),
                () -> fail("unexpected retirement"));
        var drained = new CountDownLatch(1);
        transport.duty.onDrain = drained::countDown;
        try (var resources = resources("one-owner")) {
            shard.start(ignored -> PeerAdmission.ACCEPTED, resources.executor());
            assertTrue(drained.await(3, TimeUnit.SECONDS));
            shard.close();
            assertEquals(transport.duty.pollOwner.get(), transport.duty.drainOwner.get());
            assertNotEquals(Thread.currentThread(), transport.duty.pollOwner.get());
            assertEquals(100, transport.duty.inputLimit);
            assertEquals(100, transport.duty.outputLimit);
            assertTrue(transport.duty.polls.get() >= transport.duty.drains.get());
        } finally {
            shard.close();
        }
    }

    @Test
    void ownerCloseRequestsStopWithoutJoiningItselfOrClosingActiveNativeCalls() throws Exception {
        var transport = new ControlledTransport();
        var dispatcher = new ReplicaDispatcher(List.of());
        var shard = new ProtocolShard(transport, dispatcher, () -> fail("unexpected retirement"));
        var requested = new CountDownLatch(1);
        transport.duty.onPoll = () -> {
            assertTrue(shard.onOwnerThread());
            shard.close();
            assertFalse(transport.closed);
            assertFalse(shard.terminated());
            requested.countDown();
        };
        try (var resources = resources("self-close")) {
            shard.start(ignored -> PeerAdmission.ACCEPTED, resources.executor());
            assertTrue(requested.await(3, TimeUnit.SECONDS));
            shard.close();
            assertTrue(shard.terminated());
        } finally {
            shard.close();
        }
    }

    @Test
    void pollAndPublicationFailureStopAdmissionAndInitiateRetirement() throws Exception {
        for (boolean pollFailure : List.of(true, false)) {
            var transport = new ControlledTransport();
            var retired = new CountDownLatch(1);
            var shard = new ProtocolShard(transport, new ReplicaDispatcher(List.of()), retired::countDown);
            Runnable fail = () -> { throw new IllegalStateException("injected duty failure"); };
            if (pollFailure) {
                transport.duty.onPoll = fail;
            } else {
                transport.duty.onDrain = fail;
            }
            try (var resources = resources("duty-failure")) {
                shard.start(ignored -> PeerAdmission.ACCEPTED, resources.executor());
                assertTrue(retired.await(3, TimeUnit.SECONDS));
                assertFalse(shard.running());
                assertThrows(IllegalStateException.class, shard::close);
                assertTrue(shard.terminated(), "reported failure is separate from actual exit");
                assertTrue(transport.closed);
            }
        }
    }

    @Test
    void rejectedTaskAndFailedOpenNeverAuthorizeLaterNativeUse() {
        for (boolean failOpen : List.of(true, false)) {
            var transport = new ControlledTransport();
            transport.failOpen = failOpen;
            var retired = new AtomicInteger();
            var shard = new ProtocolShard(transport, new ReplicaDispatcher(List.of()), retired::incrementAndGet);
            var executor = new QueuedExecutor();
            executor.shutdown();
            assertThrows(RuntimeException.class,
                    () -> shard.start(ignored -> PeerAdmission.ACCEPTED, executor));
            assertEquals(1, retired.get());
            assertFalse(shard.running());
            assertThrows(IllegalStateException.class, shard::close);
            assertTrue(shard.terminated());
            assertEquals(0, transport.duty.polls.get());
        }
    }

    @Test
    void closedBeforeStartCannotOpenTheTransportLater() {
        var transport = new ControlledTransport();
        var shard = new ProtocolShard(transport, new ReplicaDispatcher(List.of()), () -> {});
        shard.close();
        assertTrue(shard.terminated());
        assertThrows(IllegalStateException.class,
                () -> shard.start(ignored -> PeerAdmission.ACCEPTED, new QueuedExecutor()));
        assertEquals(0, transport.opens);
    }

    @Test
    void idleWaitUsesNetworkCapAndEarlierEligibleDeadlines() {
        assertEquals(100_000, ProtocolShard.requestedWaitNanos(1_000, Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(11, ProtocolShard.requestedWaitNanos(1_000, 1_011, 1_020));
        assertEquals(7, ProtocolShard.requestedWaitNanos(1_000, 1_011, 1_007));
        assertEquals(0, ProtocolShard.requestedWaitNanos(1_000, 999, Long.MAX_VALUE));
        assertEquals(100_000, ProtocolShard.requestedWaitNanos(-10_000, Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test
    void legacyProviderStillStartsThroughItsOriginalPort() throws Exception {
        var starts = new AtomicInteger();
        var closes = new AtomicInteger();
        PeerTransport transport = new PeerTransport() {
            @Override
            public void start(PeerInbound inbound, Executor executor) {
                starts.incrementAndGet();
            }

            @Override
            public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
        var execution = PeerExecution.create(transport, new ReplicaDispatcher(List.of()), () -> {});
        assertInstanceOf(IndependentPeerExecution.class, execution);
        var executor = new QueuedExecutor();
        execution.start(ignored -> PeerAdmission.ACCEPTED, executor);
        assertEquals(1, starts.get());
        assertEquals(1, executor.submissions);
        try (var closer = resources("legacy-close")) {
            var closing = closer.executor().submit(execution::close);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (execution.running() && System.nanoTime() < deadline) {
                java.util.concurrent.locks.LockSupport.parkNanos(100_000);
            }
            assertFalse(execution.running());
            assertFalse(closing.isDone(), "legacy close must await its accepted task's actual exit");
            executor.runQueued();
            closing.get(3, TimeUnit.SECONDS);
        }
        assertEquals(1, closes.get());
        assertTrue(execution.terminated());
    }

    @Test
    void unexpectedIndependentDispatcherExitStopsAdmissionAndRetiresReplicas() {
        var dispatcher = new ReplicaDispatcher(List.of());
        var retired = new AtomicInteger();
        var transport = new LegacyTransport();
        var execution = PeerExecution.create(transport, dispatcher, retired::incrementAndGet);
        var executor = new QueuedExecutor();
        execution.start(ignored -> PeerAdmission.ACCEPTED, executor);
        assertTrue(execution.running());
        dispatcher.close();
        executor.runQueued();
        assertFalse(execution.running(), "a terminated dispatcher cannot remain a healthy endpoint");
        assertEquals(1, retired.get());
        assertThrows(IllegalStateException.class, execution::close);
        assertTrue(execution.terminated());
        assertEquals(1, transport.closes);
    }

    @Test
    void independentProviderMayRequestCloseDuringItsOwnStartAndCloseCallbacks() {
        var transport = new LegacyTransport();
        var execution = PeerExecution.create(transport, new ReplicaDispatcher(List.of()), () -> {});
        transport.start = execution::close;
        transport.close = execution::close;
        var executor = new QueuedExecutor();
        execution.start(ignored -> PeerAdmission.ACCEPTED, executor);
        assertFalse(execution.running());
        assertEquals(0, executor.submissions);
        execution.close();
        assertTrue(execution.terminated());
        assertEquals(1, transport.closes);
    }

    @Test
    void drivenProviderMayRequestCloseDuringItsOwnOpening() {
        var transport = new ControlledTransport();
        var shard = new ProtocolShard(transport, new ReplicaDispatcher(List.of()), () -> {});
        transport.onOpen = shard::close;
        var executor = new QueuedExecutor();
        shard.start(ignored -> PeerAdmission.ACCEPTED, executor);
        assertFalse(shard.running());
        assertEquals(0, executor.submissions);
        shard.close();
        assertTrue(shard.terminated());
    }

    private static final class LegacyTransport implements PeerTransport {
        private Runnable start = () -> {};
        private Runnable close = () -> {};
        private int closes;

        @Override
        public void start(PeerInbound inbound, Executor executor) {
            start.run();
        }

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {
            closes++;
            close.run();
        }
    }

    private static ManagedExecutor resources(String name) {
        return BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "shard-test-" + name, 2, 8, ShutdownPolicy.DRAIN));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "controlled duty was not released");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static void awaitStopped(ProtocolShard shard) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (shard.running() && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        assertFalse(shard.running());
    }

    private static PeerMessage message() {
        return new PeerMessage(MessageType.VOTE, 1, new ClusterId("cluster"),
                new GroupId("unknown"), new NodeId("peer"), new byte[0]);
    }

    private static final class ControlledTransport implements DrivenPeerTransport {
        private final ControlledDuty duty = new ControlledDuty();
        private PeerInbound inbound;
        private int opens;
        private int legacyStarts;
        private volatile boolean closed;
        private boolean failOpen;
        private Runnable onOpen = () -> {};

        @Override
        public PeerTransportDuty openDuty(PeerInbound inbound, Runnable ready) {
            opens++;
            if (failOpen) {
                throw new IllegalStateException("injected open failure");
            }
            this.inbound = inbound;
            onOpen.run();
            return duty;
        }

        @Override
        public void start(PeerInbound inbound, Executor executor) {
            legacyStarts++;
            fail("a driven transport must not start its independent task");
        }

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {
            assertEquals(0, duty.active.get(), "native close raced an active duty");
            closed = true;
        }
    }

    private static final class ControlledDuty implements PeerTransportDuty {
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger polls = new AtomicInteger();
        private final AtomicInteger drains = new AtomicInteger();
        private final AtomicReference<Thread> pollOwner = new AtomicReference<>();
        private final AtomicReference<Thread> drainOwner = new AtomicReference<>();
        private Runnable onPoll = () -> {};
        private Runnable onDrain = () -> {};
        private volatile int inputLimit;
        private volatile int outputLimit;

        @Override
        public int poll(int limit) {
            active.incrementAndGet();
            try {
                inputLimit = limit;
                pollOwner.compareAndSet(null, Thread.currentThread());
                assertSame(pollOwner.get(), Thread.currentThread());
                polls.incrementAndGet();
                onPoll.run();
                return 0;
            } finally {
                active.decrementAndGet();
            }
        }

        @Override
        public int drain(int limit) {
            active.incrementAndGet();
            try {
                outputLimit = limit;
                drainOwner.compareAndSet(null, Thread.currentThread());
                assertSame(drainOwner.get(), Thread.currentThread());
                drains.incrementAndGet();
                onDrain.run();
                return 0;
            } finally {
                active.decrementAndGet();
            }
        }

        @Override
        public long nextDeadlineNanos() {
            return Long.MAX_VALUE;
        }
    }

    private static final class QueuedExecutor extends AbstractExecutorService {
        private Runnable queued;
        private int submissions;
        private boolean closed;

        @Override
        public void execute(Runnable command) {
            if (closed || queued != null) {
                throw new RejectedExecutionException("controlled executor unavailable");
            }
            submissions++;
            queued = command;
        }

        void runQueued() {
            Runnable task = queued;
            queued = null;
            if (task != null) {
                task.run();
            }
        }

        @Override
        public void shutdown() {
            closed = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            closed = true;
            Runnable task = queued;
            queued = null;
            return task == null ? List.of() : List.of(task);
        }

        @Override
        public boolean isShutdown() {
            return closed;
        }

        @Override
        public boolean isTerminated() {
            return closed && queued == null;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return isTerminated();
        }
    }
}
