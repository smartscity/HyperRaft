package io.hyperraft.transport.codec;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.function.Consumer;

final class EnvelopeCodecCompatibilityTest {
    private static final ClusterId CLUSTER = new ClusterId("c");
    private static final GroupId GROUP = new GroupId("g");
    private static final Endpoint REPLY = new Endpoint("h", 5000);

    @Test
    void preservesPeerV1Bytes() {
        byte[] fixture = hex("0101 0000000000000001 0000000163 0000000167 000000016e 00000002aabb");
        PeerMessage message = peer("n", new byte[] {(byte) 0xaa, (byte) 0xbb});
        assertArrayEquals(fixture, PeerProtocolCodec.encode(message));
        assertArrayEquals(fixture, PeerProtocolCodec.encode(PeerProtocolCodec.decode(fixture)));
        rejectsMalformedFrames(fixture, PeerProtocolCodec::decode, 10);
    }

    @Test
    void pinsWriteV4BytesAndRejectsV1() {
        byte[] fixture =
                hex("04 0000000000000001 0000000163 0000000167 0000000168 00001388 00000002aabb");
        WriteRequest request = write(new byte[] {(byte) 0xaa, (byte) 0xbb});
        assertArrayEquals(fixture, WriteRpcCodec.encodeRequest(request));
        assertArrayEquals(
                fixture, WriteRpcCodec.encodeRequest(WriteRpcCodec.decodeRequest(fixture)));
        rejectsMalformedFrames(fixture, WriteRpcCodec::decodeRequest, 9);
        byte[] old = fixture.clone();
        old[0] = 1;
        assertThrows(IllegalArgumentException.class, () -> WriteRpcCodec.decodeRequest(old));
    }

    @Test
    void preservesQueryV2Bytes() {
        byte[] fixture =
                hex(
                        "02 0000000000000001 0000000163 0000000167 0000000168 00001388 01"
                            + " 0000000000000009 00000002aabb");
        QueryRequest request = query(new byte[] {(byte) 0xaa, (byte) 0xbb});
        assertArrayEquals(fixture, QueryRpcCodec.encodeRequest(request));
        assertArrayEquals(
                fixture, QueryRpcCodec.encodeRequest(QueryRpcCodec.decodeRequest(fixture)));
        rejectsMalformedFrames(fixture, QueryRpcCodec::decodeRequest, 9);
    }

    @Test
    void boundsTextByUtf8BytesAndPreservesAbsentHints() {
        String boundary = "é".repeat(512);
        assertEquals(
                boundary,
                PeerProtocolCodec.decode(PeerProtocolCodec.encode(peer(boundary, new byte[0])))
                        .sourceNodeId()
                        .value());
        assertThrows(
                IllegalArgumentException.class,
                () -> PeerProtocolCodec.encode(peer(boundary + "a", new byte[0])));
        WriteResponse write =
                WriteResponse.failure(1, WriteStatus.NOT_LEADER, new NodeId(boundary));
        assertEquals(write, WriteRpcCodec.decodeResponse(WriteRpcCodec.encodeResponse(write)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        WriteRpcCodec.encodeResponse(
                                WriteResponse.failure(
                                        1, WriteStatus.NOT_LEADER, new NodeId(boundary + "a"))));
        QueryResponse query =
                QueryResponse.failure(1, QueryStatus.NOT_LEADER, new NodeId(boundary));
        assertEquals(
                query.leaderHint(),
                QueryRpcCodec.decodeResponse(QueryRpcCodec.encodeResponse(query)).leaderHint());
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        QueryRpcCodec.encodeResponse(
                                QueryResponse.failure(
                                        1, QueryStatus.NOT_LEADER, new NodeId(boundary + "a"))));
        assertNull(
                WriteRpcCodec.decodeResponse(
                                WriteRpcCodec.encodeResponse(
                                        WriteResponse.failure(1, WriteStatus.NOT_LEADER, null)))
                        .leaderHint());
        assertNull(
                QueryRpcCodec.decodeResponse(
                                QueryRpcCodec.encodeResponse(
                                        QueryResponse.failure(1, QueryStatus.NOT_LEADER, null)))
                        .leaderHint());
    }

    @Test
    void preservesDistinctPeerAndRpcPayloadBounds() {
        byte[] peerPayload = new byte[64 * 1024];
        byte[] rpcPayload = new byte[32 * 1024];
        assertArrayEquals(
                peerPayload,
                PeerProtocolCodec.decode(PeerProtocolCodec.encode(peer("n", peerPayload)))
                        .payload());
        assertArrayEquals(
                rpcPayload,
                WriteRpcCodec.decodeRequest(WriteRpcCodec.encodeRequest(write(rpcPayload)))
                        .commandPayload());
        assertArrayEquals(
                rpcPayload,
                QueryRpcCodec.decodeRequest(QueryRpcCodec.encodeRequest(query(rpcPayload)))
                        .queryPayload());
        assertThrows(
                IllegalArgumentException.class,
                () -> PeerProtocolCodec.encode(peer("n", new byte[64 * 1024 + 1])));
        assertThrows(
                IllegalArgumentException.class,
                () -> WriteRpcCodec.encodeRequest(write(new byte[32 * 1024 + 1])));
        assertThrows(
                IllegalArgumentException.class,
                () -> QueryRpcCodec.encodeRequest(query(new byte[32 * 1024 + 1])));
    }

    private static void rejectsMalformedFrames(
            byte[] fixture, Consumer<byte[]> decode, int textOffset) {
        assertThrows(IllegalArgumentException.class, () -> decode.accept(null));
        assertThrows(
                IllegalArgumentException.class,
                () -> decode.accept(Arrays.copyOf(fixture, fixture.length - 1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> decode.accept(Arrays.copyOf(fixture, fixture.length + 1)));
        byte[] wrongVersion = fixture.clone();
        wrongVersion[0] = 99;
        assertThrows(IllegalArgumentException.class, () -> decode.accept(wrongVersion));
        byte[] oversizedText = fixture.clone();
        // The first text field now claims 1025 bytes, exceeding the established wire bound.
        oversizedText[textOffset + 2] = 4;
        assertThrows(IllegalArgumentException.class, () -> decode.accept(oversizedText));
    }

    private static PeerMessage peer(String node, byte[] payload) {
        return new PeerMessage(MessageType.VOTE, 1, CLUSTER, GROUP, new NodeId(node), payload);
    }

    private static WriteRequest write(byte[] payload) {
        return new WriteRequest(1, CLUSTER, GROUP, REPLY, payload);
    }

    private static QueryRequest query(byte[] payload) {
        return new QueryRequest(1, CLUSTER, GROUP, REPLY, ReadConsistency.LOCAL, 9, payload);
    }

    private static byte[] hex(String value) {
        return HexFormat.of().parseHex(value.replace(" ", ""));
    }
}
