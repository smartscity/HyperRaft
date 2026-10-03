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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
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
