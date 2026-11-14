package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AeronPeerOutboundScheduleTest {
    @Test
    void boundedAttemptsServeFreshTargetsAndExpireWithoutRenewingTheDeadline(@TempDir Path root) {
        String directory = root.resolve("driver").toString();
        var clock = new AtomicLong(1_000_000);
        var attempted = new ArrayList<Long>();
        var retainedAddress = new AtomicLong();
        var wakeups = new AtomicInteger();
        var queue = new Counts();
        var sender = new AeronFrameSender((publication, bytes) -> {
            byte[] encoded = new byte[bytes.capacity()];
            bytes.getBytes(0, encoded);
            long id = PeerProtocolCodec.decode(encoded).requestId();
            attempted.add(id);
            if (id == 1) {
                retainedAddress.compareAndSet(0, bytes.addressOffset());
                assertEquals(retainedAddress.get(), bytes.addressOffset());
                return Publication.BACK_PRESSURED;
            }
            return 1;
        });
        var config = new AeronTransportConfig(directory, 2001, 4, 1, false);
        try (var driver = driver(directory);
                var aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(directory));
                var outbound = new AeronPeerOutbound(config, sender, clock::get)) {
            outbound.open(aeron, TransportObservation.disabled(), queue, wakeups::incrementAndGet);
            var first = outbound.send(new Endpoint("127.0.0.1", 31001), message(1)).toCompletableFuture();
            var second = outbound.send(new Endpoint("127.0.0.1", 31002), message(2)).toCompletableFuture();
            var third = outbound.send(new Endpoint("127.0.0.1", 31001), message(3)).toCompletableFuture();
            var fourth = outbound.send(new Endpoint("127.0.0.1", 31003), message(4)).toCompletableFuture();
            assertInstanceOf(RejectedExecutionException.class, assertThrows(CompletionException.class,
                    () -> outbound.send(new Endpoint("127.0.0.1", 31004), message(5))
                            .toCompletableFuture().join()).getCause());
            assertEquals(clock.get(), outbound.nextDeadlineNanos());
            assertEquals(1, outbound.drain(2));
            assertEquals(List.of(1L, 2L), attempted);
            assertFalse(first.isDone());
            assertTrue(second.isDone());
            assertEquals(clock.get(), outbound.nextDeadlineNanos(), "quota leftovers stay ready");
            assertEquals(2, outbound.drain(2));
            assertTrue(third.isDone());
            assertTrue(fourth.isDone());
            assertEquals(List.of(1L, 2L, 3L, 4L), attempted, "retry must not monopolize another target");
            assertEquals(1_100_000, outbound.nextDeadlineNanos());
            assertEquals(0, outbound.drain(100));
            assertEquals(4, attempted.size(), "blocked output must not spin before its retry");
            clock.set(1_100_000);
            assertEquals(0, outbound.drain(1));
            clock.set(1_999_999);
            assertEquals(0, outbound.drain(1));
            assertEquals(2_000_000, outbound.nextDeadlineNanos(), "retry is capped by original expiry");
            clock.set(2_000_000);
            assertEquals(1, outbound.drain(1));
            assertThrows(CompletionException.class, first::join);
            assertEquals(6, attempted.size(), "expiry does not make another native offer");
            assertEquals(Long.MAX_VALUE, outbound.nextDeadlineNanos());
            assertEquals(4, wakeups.get());
            assertEquals(4, queue.admitted);
            assertEquals(4, queue.drained);
            assertEquals(1, queue.rejected);
            assertThrows(IllegalArgumentException.class, () -> outbound.drain(0));
        }
    }

    @Test
    void callbackFailureFailsItsAcceptedSendAndReturnsExactlyOneCredit(@TempDir Path root) {
        String directory = root.resolve("driver").toString();
        var clock = new AtomicLong(1_000_000);
        var wakeups = new AtomicInteger();
        var queue = new Counts();
        var config = new AeronTransportConfig(directory, 2001, 1, 1000, false);
        try (var driver = driver(directory);
                var aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(directory));
                var outbound = new AeronPeerOutbound(config,
                        new AeronFrameSender((publication, bytes) -> 1), clock::get)) {
            outbound.open(aeron, TransportObservation.disabled(), queue, () -> {
                if (wakeups.getAndIncrement() == 0) {
                    throw new IllegalArgumentException("invalid readiness callback");
                }
            });
            Endpoint target = new Endpoint("127.0.0.1", 31001);
            assertInstanceOf(IllegalArgumentException.class, assertThrows(CompletionException.class,
                    () -> outbound.send(target, message(1)).toCompletableFuture().join()).getCause());
            var second = outbound.send(target, message(2)).toCompletableFuture();
            assertFalse(second.isDone());
            assertEquals(1, outbound.drain(1));
            second.join();
            assertEquals(2, queue.admitted);
            assertEquals(2, queue.drained);
            assertEquals(0, queue.rejected);
        }
    }

    @Test
    void newlyAdmittedWorkWakesBeforeRetryAndCannotStarveAnExpiredSend(@TempDir Path root) {
        String directory = root.resolve("driver").toString();
        var clock = new AtomicLong(1_000_000);
        var attempted = new ArrayList<Long>();
        var config = new AeronTransportConfig(directory, 2001, 2, 1, false);
        var sender = new AeronFrameSender((publication, bytes) -> {
            byte[] raw = new byte[bytes.capacity()];
            bytes.getBytes(0, raw);
            long id = PeerProtocolCodec.decode(raw).requestId();
            attempted.add(id);
            return id == 1 ? Publication.NOT_CONNECTED : 1;
        });
        try (var driver = driver(directory);
                var aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(directory));
                var outbound = new AeronPeerOutbound(config, sender, clock::get)) {
            outbound.open(aeron, TransportObservation.disabled(), QueueSlot.DISABLED, () -> {});
            Endpoint blocked = new Endpoint("127.0.0.1", 31001);
            Endpoint healthy = new Endpoint("127.0.0.1", 31002);
            var first = outbound.send(blocked, message(1)).toCompletableFuture();
            assertEquals(0, outbound.drain(1));
            assertEquals(1_100_000, outbound.nextDeadlineNanos());
            clock.set(1_000_010);
            var fresh = outbound.send(healthy, message(2)).toCompletableFuture();
            assertEquals(clock.get(), outbound.nextDeadlineNanos());
            assertEquals(1, outbound.drain(1));
            fresh.join();
            assertEquals(List.of(1L, 2L), attempted);
            clock.set(2_000_000);
            var later = outbound.send(healthy, message(3)).toCompletableFuture();
            assertEquals(1, outbound.drain(1));
            assertThrows(CompletionException.class, first::join);
            assertFalse(later.isDone(), "older expiry receives service before newly admitted output");
            assertEquals(1, outbound.drain(1));
            later.join();
            assertEquals(List.of(1L, 2L, 3L), attempted);
        }
    }

    private static MediaDriver driver(String directory) {
        return MediaDriver.launchEmbedded(new MediaDriver.Context().aeronDirectoryName(directory)
                .threadingMode(ThreadingMode.SHARED).dirDeleteOnShutdown(true));
    }

    private static PeerMessage message(long id) {
        return new PeerMessage(MessageType.VOTE, id, new ClusterId("c"),
                new GroupId("g"), new NodeId("n"), new byte[] {1});
    }

    private static final class Counts implements QueueSlot {
        private int admitted;
        private int drained;
        private int rejected;

        @Override
        public void admitted() {
            admitted++;
        }

        @Override
        public void drained() {
            drained++;
        }

        @Override
        public void rejected() {
            rejected++;
        }

        @Override
        public void cleared(long count) {
            fail("accepted sends must be terminally settled individually");
        }

        @Override
        public void close() {
        }
    }
}
