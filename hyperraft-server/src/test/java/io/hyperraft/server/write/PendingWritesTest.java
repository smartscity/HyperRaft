package io.hyperraft.server.write;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.state.WriteApplication;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.rpc.WriteStatus;
import io.hyperraft.transport.codec.CommandCodec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PendingWritesTest {
    @Test
    void firstReadyTerminalDoesNotAlsoRetireExpiredReceipts(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var pending = new PendingWrites(3, QueueSlot.DISABLED, ClientObservation.disabled(), () -> {});
            var first = fixture.reserve();
            assertTrue(pending.admit(() -> fixture.receipt(first, CompletableFuture.failedFuture(
                            new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE))),
                    WriteReceiptFixture::leader, WriteReceiptFixture::state));
            for (int index = 0; index < 2; index++) {
                var application = fixture.reserve();
                assertTrue(pending.admit(() -> new WriteReceipt(WriteReceiptFixture.request(), 1,
                                System.nanoTime(), 0, application, CompletableFuture::new,
                                (endpoint, response, elapsed) -> {}),
                        WriteReceiptFixture::leader, WriteReceiptFixture::state));
            }
            var deliveries = new ArrayList<Runnable>();
            for (int remaining = 2; remaining >= 0; remaining--) {
                assertEquals(1, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                        1, deliveries, 64));
                assertEquals(1, deliveries.size());
                assertEquals(remaining, pending.size());
                deliveries.clear();
            }
            assertEmpty(pending);
        }
    }

    @Test
    void firstTerminalKeepsTheCommonRemainingReadyWake(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var wakes = new AtomicInteger();
            var pending = new PendingWrites(2, QueueSlot.DISABLED,
                    ClientObservation.disabled(), wakes::incrementAndGet);
            for (int index = 0; index < 2; index++) {
                var application = fixture.reserve();
                assertTrue(pending.admit(() -> fixture.receipt(application,
                                CompletableFuture.failedFuture(new IllegalStateException("append rejected"))),
                        WriteReceiptFixture::leader, WriteReceiptFixture::state));
            }
            int before = wakes.get();
            var deliveries = new ArrayList<Runnable>();
            assertEquals(1, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    System.nanoTime(), deliveries, 64));
            assertEquals(before + 1, wakes.get(), "stopping after one terminal must still resignal the tail");
            assertEquals(1, pending.size());
            assertEquals(1, deliveries.size());
            deliveries.clear();
            assertEquals(1, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    System.nanoTime(), deliveries, 64));
            assertEquals(before + 1, wakes.get(), "empty tail needs no extra wake");
            assertEmpty(pending);
        }
    }

    @Test
    void nonterminalNoticesConsumeTheBudgetAndStillResignalTheRemainder(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var wakes = new AtomicInteger();
            var pending = new PendingWrites(10, QueueSlot.DISABLED,
                    ClientObservation.disabled(), wakes::incrementAndGet);
            for (int index = 0; index < 10; index++) {
                var application = fixture.reserve();
                assertTrue(pending.admit(() -> fixture.receipt(application, new CompletableFuture<>()),
                        WriteReceiptFixture::leader, WriteReceiptFixture::state));
            }
            fixture.publishInvalidation();
            int before = wakes.get();
            var deliveries = new ArrayList<Runnable>();
            assertEquals(4, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    System.nanoTime(), deliveries, 4));
            assertEquals(before + 1, wakes.get());
            assertTrue(deliveries.isEmpty());
            assertEquals(10, pending.size());
            assertEquals(6, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    System.nanoTime(), deliveries, 64));
            assertEquals(before + 1, wakes.get());
            pending.stop(deliveries);
            assertEquals(10, deliveries.size(), "shutdown retains its bounded terminal collection");
            assertEmpty(pending);
        }
    }

    @Test
    void oldInvalidationAfterNewTermReservationCannotConsumeTheLaterApplyNotification(
            @TempDir Path directory) throws Exception {
        Command<Long> command = new Command<>() {};
        var codec = new CommandCodec() {
            public byte[] encode(Command<?> value) {
                return new byte[] {1};
            }

            public Command<?> decode(byte[] payload) {
                return command;
            }

            public <R> byte[] encodeResult(Command<R> value, R result) {
                return new byte[] {7};
            }
        };
        var machine = new StateMachine() {
            @Override
            @SuppressWarnings("unchecked")
            public <R> R apply(Command<R> value) {
                return (R) Long.valueOf(7);
            }

            @Override
            public <R> R query(Query<R> value) {
                throw new UnsupportedOperationException();
            }
        };
        try (var worker = BoundedExecutorFactory.INSTANCE.create(
                     new ExecutorSpec("notification-test-state", 1, 8, ShutdownPolicy.DRAIN));
             var fixture = new WriteReceiptFixture(directory, new TypedStateMachineApplier(machine, codec))) {
            var pending = pending();
            // The new Leader view is visible before the previous transition's
            // invalidateWrites iteration reaches this newly reserved application.
            var newLeader = WriteReceiptFixture.view(
                    io.hyperraft.consensus.leadership.ReplicaRole.LEADER, 2, true);
            var application = fixture.reserve();
            var entry = new LogEntry(1, 2, codec.encode(command));
            application.bind(entry);
            fixture.log.append(entry);
            var append = new CompletableFuture<LogEntry>();
            var responses = new ArrayList<WriteStatus>();
            assertTrue(pending.admit(() -> new WriteReceipt(WriteReceiptFixture.request(), 2,
                            System.nanoTime(), Long.MAX_VALUE, application, () -> append,
                            (endpoint, response, elapsed) -> responses.add(response.status())),
                    () -> newLeader, () -> fixture.apply.view(WriteReceiptFixture.GROUP)));
            var deliveries = new ArrayList<Runnable>();
            fixture.publishInvalidation();
            assertEquals(1, pending.drain(() -> newLeader,
                    () -> fixture.apply.view(WriteReceiptFixture.GROUP), System.nanoTime(), deliveries, 64));
            assertTrue(deliveries.isEmpty());
            append.complete(entry);
            assertEquals(1, pending.drain(() -> newLeader,
                    () -> fixture.apply.view(WriteReceiptFixture.GROUP), System.nanoTime(), deliveries, 64));
            assertTrue(deliveries.isEmpty());

            fixture.log.commit(1);
            fixture.apply.start(worker.executor());
            fixture.apply.request(WriteReceiptFixture.GROUP);
            assertEquals(1L, fixture.apply.query(WriteReceiptFixture.GROUP,
                    () -> fixture.apply.view(WriteReceiptFixture.GROUP).appliedIndex(),
                    Long.MAX_VALUE).get(5, TimeUnit.SECONDS));
            assertEquals(1, pending.drain(() -> newLeader,
                    () -> fixture.apply.view(WriteReceiptFixture.GROUP), System.nanoTime(), deliveries, 64),
                    "actual Apply must notify again after the earlier two hints were consumed");
            assertEquals(1, deliveries.size());
            WriteResultStripe.deliver(deliveries);
            assertEquals(java.util.List.of(WriteStatus.SUCCESS), responses);
            fixture.publishInvalidation();
            assertEmpty(pending);
            assertEquals(1, responses.size());
        }
    }

    @Test
    void eachFailingViewSupplierReleasesRegistrationAndPreservesCause(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var metrics = new PrometheusObservationRegistry("c", "n", false)) {
            for (boolean failReplica : new boolean[] {true, false}) {
                var queue = new QueueAccounting();
                var pending = new PendingWrites(1, queue, ClientObservation.bind(metrics), () -> {});
                var application = fixture.reserve();
                var append = new CompletableFuture<LogEntry>();
                var failure = new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE);
                var callbacks = new AtomicInteger();
                var caught = assertThrows(WriteRegistrationFailure.class, () -> pending.admit(
                        () -> fixture.receipt(application, append,
                                (endpoint, response, elapsed) -> callbacks.incrementAndGet()),
                        () -> {
                            fixture.publishInvalidation();
                            if (failReplica) {
                                throw failure;
                            }
                            return WriteReceiptFixture.leader();
                        }, () -> { throw failure; }));
                assertSame(failure, caught.getCause());
                assertEquals(WriteApplication.State.CLOSED, application.state());
                assertEmpty(pending);
                assertEquals(1, queue.admitted);
                assertEquals(1, queue.drained);
                assertInflightZero(metrics);
                assertFalse(append.isCancelled());
                assertTrue(append.complete(new LogEntry(1, 1, new byte[] {1})));
                fixture.publishInvalidation();
                assertEmpty(pending);
                assertEquals(0, callbacks.get());
                assertCapacityReusable(pending, fixture);
                pending.close();
            }
        }
    }

    @Test
    void supplierErrorIsRethrownAfterOwnedResourcesAreReleased(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var pending = pending();
            var application = fixture.reserve();
            var append = new CompletableFuture<LogEntry>();
            var failure = new AssertionError("view failure");
            assertSame(failure, assertThrows(AssertionError.class, () -> pending.admit(
                    () -> fixture.receipt(application, append), () -> { throw failure; },
                    WriteReceiptFixture::state)));
            assertEquals(WriteApplication.State.CLOSED, application.state());
            assertFalse(append.isCancelled());
            assertEmpty(pending);
            assertCapacityReusable(pending, fixture);
        }
    }

    @Test
    void secondaryCleanupFailureDoesNotReplaceCauseOrStopCreditAndMetricRelease(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory);
             var metrics = new PrometheusObservationRegistry("c", "n", false)) {
            var primary = new IllegalStateException("view failure");
            var secondary = new IllegalArgumentException("cleanup observation failure");
            var queue = new QueueAccounting();
            queue.drainFailure = secondary;
            var pending = new PendingWrites(1, queue, ClientObservation.bind(metrics), () -> {});
            var application = fixture.reserve();
            var failure = assertThrows(WriteRegistrationFailure.class, () -> pending.admit(
                    () -> fixture.receipt(application, new CompletableFuture<>()),
                    () -> { throw primary; }, WriteReceiptFixture::state));
            assertSame(primary, failure.getCause());
            assertArrayEquals(new Throwable[] {secondary}, primary.getSuppressed());
            assertEquals(WriteApplication.State.CLOSED, application.state());
            assertEmpty(pending);
            assertInflightZero(metrics);
            queue.drainFailure = null;
            assertCapacityReusable(pending, fixture);
        }
    }

    @Test
    void factoryFailureRetainsItsPreRegistrationTypeAndReturnsCredit(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var pending = pending();
            var failure = new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE);
            assertSame(failure, assertThrows(RuntimeFailure.class,
                    () -> pending.admit(() -> { throw failure; },
                            WriteReceiptFixture::leader, WriteReceiptFixture::state)));
            var fatal = new AssertionError("factory failure");
            assertSame(fatal, assertThrows(AssertionError.class,
                    () -> pending.admit(() -> { throw fatal; },
                            WriteReceiptFixture::leader, WriteReceiptFixture::state)));
            assertEmpty(pending);
            assertCapacityReusable(pending, fixture);
        }
    }

    @Test
    void registrationKeepsDeadlineWakeWithoutAnInitialReadyNotice(@TempDir Path directory) {
        try (var fixture = new WriteReceiptFixture(directory)) {
            var wakes = new AtomicInteger();
            var pending = new PendingWrites(1, QueueSlot.DISABLED,
                    ClientObservation.disabled(), wakes::incrementAndGet);
            var application = fixture.reserve();
            var append = new CompletableFuture<LogEntry>();
            var outcome = new ArrayList<WriteStatus>();
            assertTrue(pending.admit(() -> new WriteReceipt(WriteReceiptFixture.request(), 1,
                            System.nanoTime(), 0, application, () -> append,
                            (endpoint, response, elapsed) -> outcome.add(response.status())),
                    WriteReceiptFixture::leader, WriteReceiptFixture::state));
            assertEquals(1, wakes.get(), "the earliest-deadline wake must remain");
            var deliveries = new ArrayList<Runnable>();
            assertEquals(0, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    -1, deliveries, 64), "admission must not create a ready receipt");
            assertEquals(1, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                    1, deliveries, 64));
            assertTrue(outcome.isEmpty(), "retirement does not invoke the sink");
            WriteResultStripe.deliver(deliveries);
            assertEquals(java.util.List.of(WriteStatus.UNKNOWN_OUTCOME), outcome);
            assertFalse(append.isCancelled());
            assertEmpty(pending);
        }
    }

    @Test
    void registrationFailureCannotCancelLaterCommittedBusinessApply(@TempDir Path directory)
            throws Exception {
        var applied = new CountDownLatch(1);
        try (var worker = BoundedExecutorFactory.INSTANCE.create(
                     new ExecutorSpec("registration-test-state", 1, 8, ShutdownPolicy.DRAIN));
             var fixture = new WriteReceiptFixture(directory, entry -> applied.countDown())) {
            var pending = pending();
            var application = fixture.reserve();
            var append = new CompletableFuture<LogEntry>();
            var entry = new LogEntry(1, 1, new byte[] {1});
            application.bind(entry);
            fixture.log.append(entry);
            assertThrows(WriteRegistrationFailure.class, () -> pending.admit(
                    () -> fixture.receipt(application, append),
                    () -> { throw new IllegalStateException("view unavailable"); },
                    WriteReceiptFixture::state));
            assertFalse(append.isCancelled());
            append.complete(entry);
            fixture.log.commit(1);
            fixture.apply.start(worker.executor());
            fixture.apply.request(WriteReceiptFixture.GROUP);
            assertTrue(applied.await(5, TimeUnit.SECONDS));
            assertEquals(1L, fixture.apply.query(WriteReceiptFixture.GROUP,
                    () -> fixture.apply.view(WriteReceiptFixture.GROUP).appliedIndex(),
                    Long.MAX_VALUE).get(5, TimeUnit.SECONDS));
            assertEquals(WriteApplication.State.CLOSED, application.state());
            assertEmpty(pending);
        }
    }

    private static PendingWrites pending() {
        return new PendingWrites(1, QueueSlot.DISABLED, ClientObservation.disabled(), () -> {});
    }

    private static void assertEmpty(PendingWrites pending) {
        assertEquals(0, pending.size());
        assertEquals(Long.MAX_VALUE, pending.nextDeadline());
        var deliveries = new ArrayList<Runnable>();
        assertEquals(0, pending.drain(WriteReceiptFixture::leader, WriteReceiptFixture::state,
                System.nanoTime(), deliveries, 64));
        assertTrue(deliveries.isEmpty());
    }

    private static void assertCapacityReusable(PendingWrites pending, WriteReceiptFixture fixture) {
        var replacement = fixture.reserve();
        assertTrue(pending.admit(() -> fixture.receipt(replacement, new CompletableFuture<>()),
                WriteReceiptFixture::leader, WriteReceiptFixture::state));
        assertFalse(pending.admit(() -> { throw new AssertionError("capacity must reject before factory"); },
                WriteReceiptFixture::leader, WriteReceiptFixture::state));
        var deliveries = new ArrayList<Runnable>();
        pending.stop(deliveries);
        assertEquals(1, deliveries.size());
        assertEmpty(pending);
    }

    private static void assertInflightZero(PrometheusObservationRegistry registry) {
        assertTrue(registry.scrape().contains(
                "hyperraft_client_inflight{cluster_id=\"c\",node_id=\"n\",operation=\"WRITE\"} 0.0"));
    }

    private static final class QueueAccounting implements QueueSlot {
        private int admitted;
        private int drained;
        private RuntimeException drainFailure;

        @Override
        public void admitted() {
            admitted++;
        }

        @Override
        public void drained() {
            drained++;
            if (drainFailure != null) {
                throw drainFailure;
            }
        }

        @Override
        public void cleared(long count) {
        }

        @Override
        public void rejected() {
        }

        @Override
        public void close() {
        }
    }
}
