package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/** Forces Aeron offer codes while the real adapter owns its queue, credits, and poll lifecycle. */
final class AeronOfferDisciplineTest {
    @Test
    void oneCreditAdmitsOnlyHeadAndCloseSettlesIt(@TempDir Path temporary) throws Exception {
        var calls = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 1, 5000),
                        (publication, bytes) -> {
                            calls.incrementAndGet();
                            return Publication.BACK_PRESSURED;
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            var results = transport.sendPair(endpoint(), message(), message());
            awaitAttempts(calls);
            assertFalse(results.first().toCompletableFuture().isDone());
            assertInstanceOf(RejectedExecutionException.class, assertThrows(ExecutionException.class,
                    () -> results.second().toCompletableFuture().get(1, TimeUnit.SECONDS)).getCause());
            transport.close();
            assertTrue(results.first().toCompletableFuture().isCompletedExceptionally());
            var stopped = transport.sendPair(endpoint(), message(), message());
            assertTrue(stopped.first().toCompletableFuture().isCompletedExceptionally());
            assertTrue(stopped.second().toCompletableFuture().isCompletedExceptionally());
        }
    }

    @Test
    void suffixNativeFailureDoesNotOverwriteHead(@TempDir Path temporary) throws Exception {
        var calls = new AtomicInteger();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 2, 5000),
                        (publication, bytes) -> calls.incrementAndGet() == 2 ? Publication.CLOSED : 1)) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            var results = transport.sendPair(endpoint(), message(), message());
            results.first().toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertThrows(ExecutionException.class,
                    () -> results.second().toCompletableFuture().get(3, TimeUnit.SECONDS));
            var next = transport.sendPair(endpoint(), message(), message());
            next.first().toCompletableFuture().get(3, TimeUnit.SECONDS);
            next.second().toCompletableFuture().get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void aSlowNativeOfferDoesNotBlockAdmissionOrConsumeUnboundedCredits(@TempDir Path temporary)
            throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor();
                var sender = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(temporary, 2, 10_000),
                        (publication, bytes) -> {
                            entered.countDown();
                            try {
                                if (!release.await(6, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("blocked native offer");
                                }
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                                throw new IllegalStateException(interrupted);
                            }
                            return 1;
                        })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            var first = transport.send(endpoint(), message()).toCompletableFuture();
            CompletableFuture<Void> second;
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                var target = endpoint();
                var queued = sender.submit(() -> transport.send(target, message()).toCompletableFuture());
                second = queued.get(2, TimeUnit.SECONDS);
                assertFalse(first.isDone());
                assertFalse(second.isDone());
                var overflow = transport.send(target, message()).toCompletableFuture();
                assertInstanceOf(RejectedExecutionException.class,
                        assertThrows(ExecutionException.class, () -> overflow.get(1, TimeUnit.SECONDS))
                                .getCause());
            } finally {
                release.countDown();
            }
            first.get(3, TimeUnit.SECONDS);
            second.get(3, TimeUnit.SECONDS);
            transport.send(endpoint(), message()).toCompletableFuture().get(3, TimeUnit.SECONDS);
        }
    }

    @Test
    void backPressuredOfferIsNotSuccessAndRetriesAfterCapacityReturns(@TempDir Path temporary)
            throws Exception {
        verifyRetryThenSuccess(temporary, Publication.BACK_PRESSURED);
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void adaptivePeerPollRetainsBackpressuredWorkUntilSuccess(@TempDir Path temporary) throws Exception {
        String key = "hyperraft.experimental.efficientDispatch";
        String prior = System.setProperty(key, "true");
        try {
            verifyRetryThenSuccess(temporary, Publication.BACK_PRESSURED);
        } finally {
            if (prior == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, prior);
            }
        }
    }

    @Test
    void adminActionRetainsAcceptedMessageUntilOfferSucceeds(@TempDir Path temporary)
            throws Exception {
        verifyRetryThenSuccess(temporary, Publication.ADMIN_ACTION);
    }

    private static void verifyRetryThenSuccess(Path temporary, long blockedCode) throws Exception {
        AtomicLong result = new AtomicLong(blockedCode);
        AtomicInteger attempts = new AtomicInteger();
        Endpoint local = endpoint();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport =
                        new AeronPeerTransport(
                                local,
                                config(temporary, 1, 2000),
                                (publication, bytes) -> {
                                    attempts.incrementAndGet();
                                    return result.get();
                                })) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            CompletableFuture<Void> send =
                    transport.send(endpoint(), message()).toCompletableFuture();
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
