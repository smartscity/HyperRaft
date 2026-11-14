package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/** Forces Aeron offer codes while the real adapter owns its queue, credits, and poll lifecycle. */
final class AeronOfferDisciplineTest {
    @Test
    void backPressuredOfferIsNotSuccessAndRetriesAfterCapacityReturns(@TempDir Path temporary)
            throws Exception {
        verifyRetryThenSuccess(temporary, Publication.BACK_PRESSURED);
    }

    @Test
    void adminActionRetainsAcceptedMessageUntilOfferSucceeds(@TempDir Path temporary)
            throws Exception {
        verifyRetryThenSuccess(temporary, Publication.ADMIN_ACTION);
    }

    private static void verifyRetryThenSuccess(Path temporary, long blockedCode) throws Exception {
        AtomicLong result = new AtomicLong(blockedCode);
        AtomicLong address = new AtomicLong();
        AtomicInteger attempts = new AtomicInteger();
        Endpoint local = endpoint();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport =
                        new AeronPeerTransport(
                                local,
                                config(temporary, 1, 2000),
                                (publication, bytes) -> {
                                    assertTrue(bytes.byteBuffer().isDirect());
                                    address.compareAndSet(0, bytes.addressOffset());
                                    assertEquals(address.get(), bytes.addressOffset(),
                                            "a retry must retain the same native frame");
                                    attempts.incrementAndGet();
                                    return result.get();
                                })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            CompletableFuture<Void> send =
                    transport.sendEncoded(endpoint(), PeerProtocolCodec.prepare(message())).toCompletableFuture();
            awaitAttempts(attempts);
            assertFalse(send.isDone(), "a retryable offer code must not complete the send");
            result.set(1);
            send.get(3, TimeUnit.SECONDS);
            assertTrue(attempts.get() >= 2);
        }
    }

    @Test
    void closedAndMaxPositionFailExplicitlyAndReleaseCredit(@TempDir Path temporary)
            throws Exception {
        AtomicLong result = new AtomicLong(Publication.CLOSED);
        Endpoint local = endpoint();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport =
                        new AeronPeerTransport(
                                local,
                                config(temporary, 1, 2000),
                                (publication, bytes) -> result.get())) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            assertInstanceOf(
                    IllegalStateException.class,
                    assertThrows(
                                    ExecutionException.class,
                                    () ->
                                            transport
                                                    .send(target, message())
                                                    .toCompletableFuture()
                                                    .get(3, TimeUnit.SECONDS))
                            .getCause());
            result.set(Publication.MAX_POSITION_EXCEEDED);
            assertInstanceOf(
                    IllegalStateException.class,
                    assertThrows(
                                    ExecutionException.class,
                                    () ->
                                            transport
                                                    .send(target, message())
                                                    .toCompletableFuture()
                                                    .get(3, TimeUnit.SECONDS))
                            .getCause());
            result.set(1);
            transport.send(target, message()).toCompletableFuture().get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void sustainedPressureEndsInExplicitTimeoutAndCreditReturns(@TempDir Path temporary)
            throws Exception {
        AtomicLong result = new AtomicLong(Publication.BACK_PRESSURED);
        Endpoint local = endpoint();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport =
                        new AeronPeerTransport(
                                local,
                                config(temporary, 1, 200),
                                (publication, bytes) -> result.get())) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            assertInstanceOf(
                    IllegalStateException.class,
                    assertThrows(
                                    ExecutionException.class,
                                    () ->
                                            transport
                                                    .send(target, message())
                                                    .toCompletableFuture()
                                                    .get(3, TimeUnit.SECONDS))
                            .getCause());
            result.set(1);
            transport.send(target, message()).toCompletableFuture().get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void cancellationKeepsAcceptedFrameAndCreditUntilPublicationOrClose(@TempDir Path temporary)
            throws Exception {
        AtomicLong result = new AtomicLong(Publication.NOT_CONNECTED);
        AtomicInteger attempts = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 3000),
                        (publication, bytes) -> {
                            attempts.incrementAndGet();
                            return result.get();
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            CompletableFuture<Void> accepted = transport.send(target, message()).toCompletableFuture();
            awaitAttempts(attempts);
            assertTrue(accepted.cancel(false));
            assertInstanceOf(RejectedExecutionException.class, assertThrows(ExecutionException.class,
                    () -> transport.send(target, message()).toCompletableFuture()
                            .get(1, TimeUnit.SECONDS)).getCause());
            transport.close();
            assertTrue(accepted.isCancelled());
            assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class,
                    () -> transport.send(target, message()).toCompletableFuture()
                            .get(1, TimeUnit.SECONDS)).getCause());
        }
    }

    @Test
    void successCallbackCanReenterSendThenCloseWithoutLosingAcceptedWork(@TempDir Path temporary)
            throws Exception {
        AtomicLong result = new AtomicLong(Publication.BACK_PRESSURED);
        AtomicInteger attempts = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 3000),
                        (publication, bytes) -> {
                            attempts.incrementAndGet();
                            return result.get();
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            CompletableFuture<Void> first = transport.send(target, message()).toCompletableFuture();
            awaitAttempts(attempts);
            CompletableFuture<Void> callback = first.thenRun(() -> {
                CompletableFuture<Void> second = transport.send(target, message()).toCompletableFuture();
                assertFalse(second.isDone(), "success returns credit before invoking callbacks");
                transport.close();
                assertTrue(second.isCompletedExceptionally());
            });
            result.set(1);
            callback.get(3, TimeUnit.SECONDS);
            assertTrue(first.isDone());
        }
    }

    @Test
    void publicationFailureDoesNotDropQueuedSendOrItsCredit(@TempDir Path temporary)
            throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 3000),
                        (publication, bytes) -> {
                            if (attempts.getAndIncrement() == 0) {
                                throw new IllegalArgumentException("injected publication failure");
                            }
                            return 1;
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            assertInstanceOf(IllegalArgumentException.class, assertThrows(ExecutionException.class,
                    () -> transport.send(target, message()).toCompletableFuture()
                            .get(3, TimeUnit.SECONDS)).getCause());
            transport.send(target, message()).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(2, attempts.get());
        }
    }

    @Test
    void closeWaitsForTheActiveOfferBeforeReleasingItsFrame(@TempDir Path temporary)
            throws Exception {
        CountDownLatch offering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch closing = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor();
                var closer = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 3000),
                        (publication, bytes) -> {
                            offering.countDown();
                            try {
                                assertTrue(release.await(3, TimeUnit.SECONDS));
                            } catch (InterruptedException exception) {
                                throw new IllegalStateException(exception);
                            }
                            assertTrue(bytes.getByte(0) > 0, "active lease must still be readable");
                            return 1;
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            CompletableFuture<Void> send = transport.sendEncoded(endpoint(), PeerProtocolCodec.prepare(message())).toCompletableFuture();
            assertTrue(offering.await(3, TimeUnit.SECONDS));
            var close = closer.submit(() -> {
                closing.countDown();
                transport.close();
            });
            assertTrue(closing.await(3, TimeUnit.SECONDS));
            assertFalse(close.isDone());
            release.countDown();
            send.get(3, TimeUnit.SECONDS);
            close.get(3, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
    }

    @Test
    void throwingQueueObservationFailsTheFutureWithoutDuplicatingAdmissionCredit(@TempDir Path temporary)
            throws Exception {
        AtomicLong result = new AtomicLong(1);
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 3000),
                        (publication, bytes) -> result.get())) {
            transport.attachOutboundQueue(ignored -> throwingDrain());
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            assertInstanceOf(IllegalArgumentException.class, assertThrows(ExecutionException.class,
                    () -> transport.send(target, message()).toCompletableFuture()
                            .get(3, TimeUnit.SECONDS)).getCause());
            result.set(Publication.BACK_PRESSURED);
            CompletableFuture<Void> accepted = transport.send(target, message()).toCompletableFuture();
            assertFalse(accepted.isDone());
            assertInstanceOf(RejectedExecutionException.class, assertThrows(ExecutionException.class,
                    () -> transport.send(target, message()).toCompletableFuture()
                            .get(1, TimeUnit.SECONDS)).getCause());
            transport.close();
            assertTrue(accepted.isCompletedExceptionally());
        }
    }

    @Test
    void throwingDrainDuringCloseStillSettlesEveryAcceptedSend(@TempDir Path temporary)
            throws Exception {
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 2, 3000),
                        (publication, bytes) -> Publication.NOT_CONNECTED)) {
            transport.attachOutboundQueue(ignored -> throwingDrain());
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            CompletableFuture<Void> first = transport.send(target, message()).toCompletableFuture();
            CompletableFuture<Void> second = transport.send(target, message()).toCompletableFuture();
            transport.close();
            for (CompletableFuture<Void> future : List.of(first, second)) {
                assertInstanceOf(IllegalStateException.class, assertThrows(ExecutionException.class,
                        () -> future.get(1, TimeUnit.SECONDS)).getCause());
            }
        }
    }

    private static QueueSlot throwingDrain() {
        return new QueueSlot() {
            @Override
            public void admitted() {}

            @Override
            public void drained() {
                throw new IllegalArgumentException("injected queue observation failure");
            }

            @Override
            public void cleared(long count) {}

            @Override
            public void rejected() {}

            @Override
            public void close() {}
        };
    }

    private static AeronTransportConfig config(Path temporary, int capacity, long timeout) {
        return new AeronTransportConfig(
                temporary.resolve("aeron").toString(), 2001, capacity, timeout, true);
    }

    private static Endpoint endpoint() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return new Endpoint("127.0.0.1", socket.getLocalPort());
        }
    }

    private static PeerMessage message() {
        return new PeerMessage(
                MessageType.VOTE,
                1,
                new ClusterId("test-cluster"),
                new GroupId("test-group"),
                new NodeId("test-node"),
                new byte[] {1});
    }

    private static void awaitAttempts(AtomicInteger attempts) {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (attempts.get() == 0 && System.nanoTime() < deadline) {
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        assertTrue(attempts.get() > 0, "Aeron poller did not attempt the send");
    }
}
