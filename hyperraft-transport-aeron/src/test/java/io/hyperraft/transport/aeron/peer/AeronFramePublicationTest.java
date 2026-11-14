package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.aeron.Publication;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.aeron.protocol.DataHeaderFlyweight;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.agrona.BufferUtil;
import org.agrona.concurrent.UnsafeBuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class AeronFramePublicationTest {
    @Test
    void realClaimAndFragmentedOfferDeliverUnchangedMessages(@TempDir Path temporary)
            throws Exception {
        String directory = temporary.resolve("shared-driver").toString();
        AtomicInteger claims = new AtomicInteger();
        AtomicInteger offers = new AtomicInteger();
        AeronFrameSender sender = new AeronFrameSender((publication, length, claim) -> {
            long position = publication.tryClaim(length, claim);
            if (position > 0) {
                claims.incrementAndGet();
            }
            return position;
        }, (publication, bytes) -> {
            assertTrue(bytes.byteBuffer().isDirect());
            assertTrue(bytes.capacity() > publication.maxPayloadLength());
            long position = publication.offer(bytes);
            if (position > 0) {
                offers.incrementAndGet();
            }
            return position;
        }, Integer.MAX_VALUE);
        ArrayBlockingQueue<PeerMessage> received = new ArrayBlockingQueue<>(8);
        Endpoint destination = endpoint();
        try (MediaDriver driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                        .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnShutdown(true));
                var workers = Executors.newFixedThreadPool(2);
                var receiver = new AeronPeerTransport(destination, config(directory, false));
                var source = new AeronPeerTransport(endpoint(), config(directory, false), sender)) {
            receiver.start(message -> {
                received.add(message);
                return PeerAdmission.ACCEPTED;
            }, workers);
            source.start(ignored -> PeerAdmission.ACCEPTED, workers);
            for (int size : new int[] {29, PeerProtocolCodec.MAX_PAYLOAD_BYTES}) {
                for (boolean prepared : new boolean[] {false, true}) {
                    byte[] payload = new byte[size];
                    Arrays.fill(payload, (byte) (size % 127));
                    PeerMessage message = message(payload);
                    (prepared ? source.sendEncoded(destination, PeerProtocolCodec.prepare(message))
                            : source.send(destination, message)).toCompletableFuture().get(5, TimeUnit.SECONDS);
                    PeerMessage actual = received.poll(5, TimeUnit.SECONDS);
                    assertArrayEquals(PeerProtocolCodec.encode(message), PeerProtocolCodec.encode(actual));
                }
            }
            assertEquals(2, claims.get());
            assertEquals(2, offers.get());
        }
    }

    @Test
    void claimWritesAtNestedBufferOffsetAndPublishesOnlyAfterEncoding(@TempDir Path temporary)
            throws Exception {
        ByteBuffer storage = ByteBuffer.allocateDirect(4096);
        int frameOffset = 13 + 47;
        AtomicInteger offers = new AtomicInteger();
        AeronFrameSender sender = new AeronFrameSender((publication, length, claim) -> {
            claim.wrap(new UnsafeBuffer(storage, 13, 3000), 47,
                    DataHeaderFlyweight.HEADER_LENGTH + length);
            claim.headerType(DataHeaderFlyweight.HDR_TYPE_DATA);
            storage.position(2).limit(3);
            return 1;
        }, (publication, bytes) -> {
            offers.incrementAndGet();
            return 1;
        }, Integer.MAX_VALUE);
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(),
                        config(temporary.resolve("offset").toString(), true), sender)) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            PeerMessage message = message(new byte[] {1, 2, 3});
            transport.send(endpoint(), message).toCompletableFuture().get(3, TimeUnit.SECONDS);
            byte[] expected = PeerProtocolCodec.encode(message);
            byte[] actual = new byte[expected.length];
            assertEquals(2, storage.position());
            assertEquals(3, storage.limit());
            storage.clear();
            storage.position(frameOffset + DataHeaderFlyweight.HEADER_LENGTH).get(actual);
            assertArrayEquals(expected, actual);
            assertEquals(expected.length + DataHeaderFlyweight.HEADER_LENGTH,
                    storage.order(ByteOrder.LITTLE_ENDIAN).getInt(frameOffset));
            assertEquals(0, offers.get());
        } finally {
            BufferUtil.free(storage);
        }
    }

    @Test
    void failedEncodingAbortsClaimAndNextSendCanUseReturnedCredit(@TempDir Path temporary)
            throws Exception {
        AtomicBoolean invalidView = new AtomicBoolean(true);
        ByteBuffer storage = ByteBuffer.allocateDirect(4096);
        byte[] heap = new byte[4096];
        AeronFrameSender sender = new AeronFrameSender((publication, length, claim) -> {
            UnsafeBuffer backing = invalidView.get() ? new UnsafeBuffer(heap) : new UnsafeBuffer(storage);
            claim.wrap(backing, 0, DataHeaderFlyweight.HEADER_LENGTH + length);
            claim.headerType(DataHeaderFlyweight.HDR_TYPE_DATA);
            return 1;
        }, Publication::offer, Integer.MAX_VALUE);
        try (var workers = Executors.newSingleThreadExecutor();
                var transport = new AeronPeerTransport(endpoint(),
                        new AeronTransportConfig(temporary.resolve("abort").toString(),
                                2001, 1, 3000, true), sender)) {
            transport.start(ignored -> PeerAdmission.ACCEPTED, workers);
            Endpoint target = endpoint();
            assertThrows(ExecutionException.class,
                    () -> transport.send(target, message(new byte[3]))
                            .toCompletableFuture().get(3, TimeUnit.SECONDS));
            assertEquals(DataHeaderFlyweight.HDR_TYPE_PAD,
                    ByteBuffer.wrap(heap).order(ByteOrder.LITTLE_ENDIAN)
                            .getShort(DataHeaderFlyweight.TYPE_FIELD_OFFSET));
            assertTrue(ByteBuffer.wrap(heap).order(ByteOrder.LITTLE_ENDIAN).getInt(0) > 0);
            invalidView.set(false);
            transport.send(target, message(new byte[3])).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(DataHeaderFlyweight.HDR_TYPE_DATA,
                    storage.order(ByteOrder.LITTLE_ENDIAN).getShort(DataHeaderFlyweight.TYPE_FIELD_OFFSET));
        } finally {
            BufferUtil.free(storage);
        }
    }

    private static AeronTransportConfig config(String directory, boolean embedded) {
        return new AeronTransportConfig(directory, 2001, 4, 4000, embedded);
    }

    private static Endpoint endpoint() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return new Endpoint("127.0.0.1", socket.getLocalPort());
        }
    }

    private static PeerMessage message(byte[] payload) {
        return new PeerMessage(MessageType.REPLICATION, 1,
                new ClusterId("c"), new GroupId("g"), new NodeId("n"), payload);
    }
}
