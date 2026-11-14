package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.Publication;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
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
import io.hyperraft.transport.peer.PeerTransportDuty;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(20)
class AeronDrivenTransportTest {
    @Test
    void openDutySubmitsNoWorkAndRejectsASecondExecutionMode(@TempDir Path root) throws Exception {
        var attempts = new AtomicInteger();
        var ready = new AtomicInteger();
        try (var transport = new AeronPeerTransport(endpoint(), config(root, true),
                (publication, bytes) -> {
                    attempts.incrementAndGet();
                    return 1;
                })) {
            PeerTransportDuty duty = transport.openDuty(ignored -> PeerAdmission.ACCEPTED,
                    ready::incrementAndGet);
            CompletableFuture<Void> sent = transport.send(endpoint(), message(29)).toCompletableFuture();
            assertEquals(0, attempts.get(), "open must not submit a hidden peer poll task");
            assertFalse(sent.isDone());
            assertEquals(1, ready.get());
            assertThrows(IllegalStateException.class,
                    () -> transport.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {}));
            assertThrows(IllegalStateException.class,
                    () -> transport.start(ignored -> PeerAdmission.ACCEPTED, task -> fail("second worker")));
            assertEquals(1, duty.drain(1));
            sent.join();
            assertEquals(1, attempts.get());
            transport.close();
            assertEquals(0, duty.poll(1));
            assertEquals(0, duty.drain(1));
            assertEquals(Long.MAX_VALUE, duty.nextDeadlineNanos());
            assertThrows(IllegalStateException.class,
                    () -> transport.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {}));
        }
    }

    @Test
    void realDrivenClaimAndFragmentedOfferRetainBackpressuredInbound(@TempDir Path root) throws Exception {
        String directory = root.resolve("shared-driver").toString();
        var claims = new AtomicInteger();
        var offers = new AtomicInteger();
        var admissions = new AtomicInteger();
        var accept = new AtomicBoolean();
        var received = new ArrayList<PeerMessage>();
        var sender = new AeronFrameSender((publication, length, claim) -> {
            long result = publication.tryClaim(length, claim);
            if (result > 0) {
                claims.incrementAndGet();
            }
            return result;
        }, (publication, bytes) -> {
            long result = publication.offer(bytes);
            if (result > 0) {
                offers.incrementAndGet();
            }
            return result;
        }, Integer.MAX_VALUE);
        Endpoint destination = endpoint();
        var config = new AeronTransportConfig(directory, 2001, 4, 4000, false);
        try (var driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                        .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnShutdown(true));
                var source = new AeronPeerTransport(endpoint(), config, sender);
                var receiver = new AeronPeerTransport(destination, config)) {
            PeerTransportDuty sendDuty = source.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {});
            PeerTransportDuty receiveDuty = receiver.openDuty(decoded -> {
                admissions.incrementAndGet();
                if (!accept.get()) {
                    return PeerAdmission.BACKPRESSURED;
                }
                received.add(decoded);
                return PeerAdmission.ACCEPTED;
            }, () -> {});
            for (int size : new int[] {29, PeerProtocolCodec.MAX_PAYLOAD_BYTES}) {
                int before = received.size();
                PeerMessage message = message(size);
                var sent = source.sendEncoded(destination, PeerProtocolCodec.prepare(message)).toCompletableFuture();
                if (!accept.get()) {
                    driveUntil(sendDuty, receiveDuty, () -> admissions.get() > 0);
                    assertEquals(0, received.size());
                    accept.set(true);
                }
                driveUntil(sendDuty, receiveDuty, () -> sent.isDone() && received.size() == before + 1);
                sent.join();
                assertArrayEquals(PeerProtocolCodec.encode(message),
                        PeerProtocolCodec.encode(received.getLast()));
            }
            assertEquals(1, claims.get());
            assertEquals(1, offers.get());
            assertEquals(2, received.size(), "ABORT must not duplicate successful admission");
        }
    }

    @Test
    void closeInsideDrivenCompletionSettlesQueuedWorkWithoutReenteringNativeCalls(@TempDir Path root)
            throws Exception {
        try (var transport = new AeronPeerTransport(endpoint(), config(root, true),
                (publication, bytes) -> 1)) {
            var duty = transport.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {});
            Endpoint target = endpoint();
            var first = transport.send(target, message(29)).toCompletableFuture();
            var callback = first.thenRun(() -> {
                var second = transport.send(target, message(29)).toCompletableFuture();
                assertFalse(second.isDone());
                transport.close();
                assertTrue(second.isCompletedExceptionally());
            });
            assertEquals(1, duty.drain(1));
            callback.join();
            assertEquals(0, duty.poll(1));
            assertEquals(0, duty.drain(1));
        }
    }

    @Test
    void rejectedAndOldQueuedTasksCannotTouchAReplacementLegacyGeneration(@TempDir Path root) throws Exception {
        try (var rejected = new AeronPeerTransport(endpoint(), config(root.resolve("rejected"), true))) {
            assertThrows(RejectedExecutionException.class, () -> rejected.start(
                    ignored -> PeerAdmission.ACCEPTED,
                    task -> { throw new RejectedExecutionException("rejected"); }));
            assertThrows(CompletionException.class,
                    () -> rejected.send(new Endpoint("127.0.0.1", 31001), message(29)).toCompletableFuture().join());
            assertThrows(IllegalStateException.class,
                    () -> rejected.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {}));
        }
        var queued = new ArrayList<Runnable>();
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(), config(root.resolve("queued"), true),
                        (publication, bytes) -> 1)) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, queued::add);
            var accepted = transport.send(endpoint(), message(29)).toCompletableFuture();
            transport.close();
            assertTrue(accepted.isCompletedExceptionally());
            transport.start(ignored -> PeerAdmission.ACCEPTED, queued::add);
            var next = transport.send(endpoint(), message(29)).toCompletableFuture();
            queued.getFirst().run();
            assertFalse(next.isDone(), "the stale task must not poll or close the new generation");
            var active = workers.submit(queued.getLast());
            next.get(3, TimeUnit.SECONDS);
            transport.close();
            active.get(3, TimeUnit.SECONDS);
        }
        try (var unopened = new AeronPeerTransport(endpoint(), config(root.resolve("unopened"), true))) {
            unopened.close();
            unopened.start(ignored -> PeerAdmission.ACCEPTED, ignored -> {});
        }
    }

    @Test
    void legacyRestartWaitsForTheActualNativePollExit(@TempDir Path root) throws Exception {
        String directory = root.resolve("shared-driver").toString();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var exited = new CountDownLatch(1);
        Endpoint destination = endpoint();
        var config = new AeronTransportConfig(directory, 2001, 4, 4000, false);
        try (var driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                        .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnShutdown(true));
                var worker = Executors.newSingleThreadExecutor();
                var receiver = new AeronPeerTransport(destination, config);
                var sender = new AeronPeerTransport(endpoint(), config)) {
            receiver.start(decoded -> {
                entered.countDown();
                try {
                    assertTrue(release.await(3, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(failure);
                }
                return PeerAdmission.ACCEPTED;
            }, task -> worker.execute(() -> {
                try {
                    task.run();
                } finally {
                    exited.countDown();
                }
            }));
            var duty = sender.openDuty(ignored -> PeerAdmission.ACCEPTED, () -> {});
            sender.send(destination, message(29));
            long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
            while (entered.getCount() != 0 && System.nanoTime() < deadline) {
                duty.drain(1);
                LockSupport.parkNanos(100_000);
            }
            assertEquals(0, entered.getCount());
            receiver.close();
            assertEquals(1, exited.getCount(), "close must not mistake request-to-stop for actual exit");
            assertThrows(IllegalStateException.class,
                    () -> receiver.start(ignored -> PeerAdmission.ACCEPTED, worker));
            release.countDown();
            assertTrue(exited.await(3, TimeUnit.SECONDS));
            receiver.start(ignored -> PeerAdmission.ACCEPTED, worker);
        } finally {
            release.countDown();
        }
    }

    @Test
    void failedNativeReleaseNeverAuthorizesAnotherLegacyGeneration(@TempDir Path root) throws Exception {
        var transport = new AeronPeerTransport(endpoint(), config(root, true));
        var failure = new IllegalArgumentException("queue registration release failed");
        transport.attachOutboundQueue(ignored -> new QueueSlot() {
            @Override
            public void admitted() {
            }

            @Override
            public void drained() {
            }

            @Override
            public void cleared(long count) {
            }

            @Override
            public void rejected() {
            }

            @Override
            public void close() {
                throw failure;
            }
        });
        var queued = new ArrayList<Runnable>();
        transport.start(ignored -> PeerAdmission.ACCEPTED, queued::add);
        assertSame(failure, assertThrows(IllegalArgumentException.class, transport::close));
        queued.getFirst().run();
        assertThrows(IllegalStateException.class,
                () -> transport.start(ignored -> PeerAdmission.ACCEPTED, queued::add));
        assertSame(failure, assertThrows(IllegalArgumentException.class, transport::close));
    }

    private static void driveUntil(PeerTransportDuty sender, PeerTransportDuty receiver,
            BooleanSupplier complete) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!complete.getAsBoolean() && System.nanoTime() < deadline) {
            assertTrue(sender.poll(1) <= 1);
            assertTrue(receiver.poll(1) <= 1);
            assertTrue(sender.drain(1) <= 1);
            assertTrue(receiver.drain(1) <= 1);
            LockSupport.parkNanos(100_000);
        }
        assertTrue(complete.getAsBoolean(), "native duty did not finish within the test deadline");
    }

    private static AeronTransportConfig config(Path root, boolean embedded) {
        return new AeronTransportConfig(root.resolve("aeron").toString(), 2001, 4, 3000, embedded);
    }

    private static Endpoint endpoint() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return new Endpoint("127.0.0.1", socket.getLocalPort());
        }
    }

    private static PeerMessage message(int size) {
        byte[] payload = new byte[size];
        Arrays.fill(payload, (byte) (size % 127));
        return new PeerMessage(MessageType.REPLICATION, size, new ClusterId("c"),
                new GroupId("g"), new NodeId("n"), payload);
    }
}
