package io.hyperraft.transport.peer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import io.hyperraft.core.endpoint.Endpoint;

final class PeerEncodingTest {
    @Test
    void writesGoldenBytesAtHeapAndDirectOffsetsForEveryMessageType() {
        for (MessageType type : MessageType.values()) {
            PeerMessage message = message(type, new byte[] {(byte) 0xaa, (byte) 0xbb});
            String version = type == MessageType.TIMEOUT_NOW ? "02" : "01";
            byte[] expected = HexFormat.of().parseHex(version + "%02x".formatted(type.code())
                    + "0000000000000001" + "0000000163" + "0000000167"
                    + "000000016e" + "00000002aabb");
            PeerProtocolCodec.Encoding encoding = PeerProtocolCodec.prepare(message);
            assertArrayEquals(expected, PeerProtocolCodec.encode(message));
            for (ByteBuffer target : new ByteBuffer[] {
                    ByteBuffer.allocate(256), ByteBuffer.allocateDirect(256)}) {
                target.order(ByteOrder.LITTLE_ENDIAN).position(17);
                encoding.writeTo(target);
                assertEquals(17 + expected.length, target.position());
                assertEquals(ByteOrder.LITTLE_ENDIAN, target.order());
                byte[] actual = new byte[expected.length];
                target.position(17).get(actual);
                assertArrayEquals(expected, actual);
                assertArrayEquals(message.payload(), PeerProtocolCodec.decode(actual).payload());
            }
        }
    }

    @Test
    void encodingRetainsDefensiveCopyAcrossRetriesAndRejectsShortDestination() {
        byte[] payload = {3, 4, 5};
        PeerMessage message = message(MessageType.REPLICATION, payload);
        PeerProtocolCodec.Encoding encoding = PeerProtocolCodec.prepare(message);
        payload[0] = 99;
        message.payload()[1] = 99;
        ByteBuffer first = ByteBuffer.allocate(encoding.length());
        ByteBuffer second = ByteBuffer.allocate(encoding.length());
        encoding.writeTo(first);
        encoding.writeTo(second);
        assertArrayEquals(first.array(), second.array());
        assertArrayEquals(new byte[] {3, 4, 5}, PeerProtocolCodec.decode(first.array()).payload());
        ByteBuffer shortTarget = ByteBuffer.allocate(encoding.length() - 1);
        assertThrows(IllegalArgumentException.class, () -> encoding.writeTo(shortTarget));
        assertEquals(0, shortTarget.position());
        assertArrayEquals(new byte[shortTarget.capacity()], shortTarget.array());
    }

    @Test
    void exactMaximumFrameFitsAndOversizedPayloadAndIdentityAreRejected() {
        String id = "é".repeat(512);
        PeerMessage message = new PeerMessage(MessageType.REPLICATION, 1,
                new ClusterId(id), new GroupId(id), new NodeId(id),
                new byte[PeerProtocolCodec.MAX_PAYLOAD_BYTES]);
        PeerProtocolCodec.Encoding encoding = PeerProtocolCodec.prepare(message);
        assertEquals(PeerProtocolCodec.MAX_FRAME_BYTES, encoding.length());
        ByteBuffer destination = ByteBuffer.allocate(encoding.length());
        encoding.writeTo(destination);
        assertEquals(PeerProtocolCodec.MAX_PAYLOAD_BYTES,
                PeerProtocolCodec.decode(destination.array()).payload().length);
        assertThrows(IllegalArgumentException.class, () -> PeerProtocolCodec.prepare(
                message(MessageType.REPLICATION, new byte[PeerProtocolCodec.MAX_PAYLOAD_BYTES + 1])));
        assertThrows(IllegalArgumentException.class, () -> PeerProtocolCodec.prepare(
                new PeerMessage(MessageType.VOTE, 1, new ClusterId(id + "x"),
                        new GroupId("g"), new NodeId("n"), new byte[0])));
    }

    @Test
    void preparedPayloadMatchesOldEnvelopeAndLegacyTransportFallback() {
        PeerMessage old = message(MessageType.REPLICATION, new byte[] {7, 8});
        var encoding = PeerProtocolCodec.prepare(new PeerHeader(old.type(), old.requestId(),
                old.clusterId(), old.groupId(), old.sourceNodeId()), new PayloadEncoding() {
                    @Override
                    public int length() {
                        return 2;
                    }

                    @Override
                    public void writeTo(ByteBuffer destination) {
                        destination.put((byte) 7).put((byte) 8);
                    }
                });
        ByteBuffer target = ByteBuffer.allocateDirect(encoding.length());
        encoding.writeTo(target);
        byte[] actual = new byte[target.position()];
        target.flip().get(actual);
        assertArrayEquals(PeerProtocolCodec.encode(old), actual);
        PeerTransport legacy = new PeerTransport() {
            @Override
            public void start(PeerInbound inbound, Executor executor) {}

            @Override
            public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                assertArrayEquals(PeerProtocolCodec.encode(old), PeerProtocolCodec.encode(message));
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public void close() {}
        };
        legacy.sendEncoded(new Endpoint("localhost", 1000), encoding).toCompletableFuture().join();
    }

    @Test
    void confinesPayloadWritesAndRejectsIncorrectDeclaredLengths() {
        for (int written : new int[] {0, 2}) {
            var header = new PeerHeader(MessageType.REPLICATION, 1,
                    new ClusterId("c"), new GroupId("g"), new NodeId("n"));
            var encoding = PeerProtocolCodec.prepare(header, new PayloadEncoding() {
                @Override
                public int length() {
                    return 1;
                }

                @Override
                public void writeTo(ByteBuffer destination) {
                    assertEquals(1, destination.capacity(), "even clear() cannot escape the payload region");
                    destination.clear();
                    for (int i = 0; i < written; i++) {
                        destination.put((byte) 9);
                    }
                }
            });
            ByteBuffer target = ByteBuffer.allocate(encoding.length() + 4);
            assertThrows(RuntimeException.class, () -> encoding.writeTo(target));
            assertEquals(0, target.get(encoding.length()), "payload cannot overwrite the next frame");
        }
    }

    private static PeerMessage message(MessageType type, byte[] payload) {
        return new PeerMessage(type, 1, new ClusterId("c"), new GroupId("g"), new NodeId("n"), payload);
    }
}
