package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.logbuffer.ControlledFragmentHandler.Action;
import io.aeron.logbuffer.Header;
import io.aeron.protocol.DataHeaderFlyweight;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class AeronPeerDutyTest {
    @Test
    void concurrentCallerIsRejectedAndNativeReleaseWaitsForTheActiveCall() throws Exception {
        var entered = new CountDownLatch(1);
        var releasePoll = new CountDownLatch(1);
        var releases = new AtomicInteger();
        var seenLimit = new AtomicInteger();
        var duty = new AeronPeerDuty((handler, limit) -> {
            seenLimit.set(limit);
            entered.countDown();
            await(releasePoll);
            assertEquals(0, releases.get(), "native resources remain available throughout poll");
            return 1;
        }, ignored -> PeerAdmission.ACCEPTED, outbound(), TransportObservation.disabled());
        try (var worker = Executors.newSingleThreadExecutor()) {
            var active = worker.submit(() -> duty.poll(7));
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> duty.poll(1));
            assertThrows(IllegalStateException.class, () -> duty.drain(1));
            duty.stop(releases::incrementAndGet);
            assertEquals(0, duty.poll(1));
            assertEquals(0, duty.drain(1));
            assertEquals(Long.MAX_VALUE, duty.nextDeadlineNanos());
            assertEquals(0, releases.get());
            releasePoll.countDown();
            assertEquals(1, active.get(3, TimeUnit.SECONDS));
            assertEquals(7, seenLimit.get());
            assertEquals(1, releases.get());
            duty.stop(releases::incrementAndGet);
            assertEquals(1, releases.get());
        } finally {
            releasePoll.countDown();
        }
    }

    @Test
    void failurePropagatesAndReentrantCallsCannotCreateAnotherNativeOwner() {
        var reference = new AtomicReference<AeronPeerDuty>();
        var fail = new AtomicBoolean(true);
        var released = new AtomicInteger();
        var duty = new AeronPeerDuty((handler, limit) -> {
            assertThrows(IllegalStateException.class, () -> reference.get().drain(1));
            if (fail.getAndSet(false)) {
                throw new IllegalArgumentException("poll failure");
            }
            reference.get().stop(released::incrementAndGet);
            assertEquals(0, released.get(), "reentrant close must defer native release");
            return 0;
        }, ignored -> PeerAdmission.ACCEPTED, outbound(), TransportObservation.disabled());
        reference.set(duty);
        assertThrows(IllegalArgumentException.class, () -> duty.poll(1));
        assertEquals(0, duty.poll(1));
        assertEquals(1, released.get());
        assertThrows(IllegalArgumentException.class, () -> duty.poll(0));
        assertThrows(IllegalArgumentException.class, () -> duty.drain(-1));
    }

    @Test
    void fragmentAbortRetriesAdmissionWithoutCountingBackpressureAsProgress() {
        var admission = new AtomicReference<>(PeerAdmission.BACKPRESSURED);
        var action = new AtomicReference<Action>();
        var accepted = new AtomicInteger();
        byte[] raw = PeerProtocolCodec.encode(message());
        var payload = new UnsafeBuffer(raw);
        var headerBytes = new UnsafeBuffer(new byte[DataHeaderFlyweight.HEADER_LENGTH]);
        headerBytes.putByte(DataHeaderFlyweight.FLAGS_FIELD_OFFSET, (byte) 0xc0);
        var header = new Header(0, 16);
        header.buffer(headerBytes);
        var duty = new AeronPeerDuty((handler, limit) -> {
            action.set(handler.onFragment(payload, 0, raw.length, header));
            return 1;
        }, decoded -> {
            assertArrayEquals(raw, PeerProtocolCodec.encode(decoded));
            if (admission.get() == PeerAdmission.ACCEPTED) {
                accepted.incrementAndGet();
            }
            return admission.get();
        }, outbound(), TransportObservation.disabled());
        assertEquals(0, duty.poll(1));
        assertEquals(Action.ABORT, action.get());
        assertEquals(0, accepted.get());
        admission.set(PeerAdmission.ACCEPTED);
        assertEquals(1, duty.poll(1));
        assertEquals(Action.CONTINUE, action.get());
        assertEquals(1, accepted.get());
        admission.set(PeerAdmission.STOPPED);
        assertEquals(1, duty.poll(1));
        assertEquals(Action.BREAK, action.get());
        duty.stop(() -> {});
    }

    @Test
    void nativeReleaseFailureIsSuppressedOntoTheOriginalDutyFailure() {
        var reference = new AtomicReference<AeronPeerDuty>();
        var original = new IllegalStateException("original poll failure");
        var cleanup = new IllegalArgumentException("native release failure");
        var duty = new AeronPeerDuty((handler, limit) -> {
            reference.get().stop(() -> { throw cleanup; });
            throw original;
        }, ignored -> PeerAdmission.ACCEPTED, outbound(), TransportObservation.disabled());
        reference.set(duty);
        assertSame(original, assertThrows(IllegalStateException.class, () -> duty.poll(1)));
        assertArrayEquals(new Throwable[] {cleanup}, original.getSuppressed());
        assertEquals(0, duty.poll(1));
    }

    private static AeronPeerOutbound outbound() {
        return new AeronPeerOutbound(new AeronTransportConfig("unused", 2001, 4, 1000, false),
                new AeronFrameSender());
    }

    private static PeerMessage message() {
        return new PeerMessage(MessageType.VOTE, 1, new ClusterId("c"),
                new GroupId("g"), new NodeId("n"), new byte[] {1});
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(3, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
