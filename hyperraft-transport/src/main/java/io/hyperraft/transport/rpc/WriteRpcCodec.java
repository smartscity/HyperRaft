package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/**
 * Bounded wire envelope. Command payload remains opaque at this boundary.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class WriteRpcCodec {
    public static final int MAX_COMMAND_BYTES = 32 * 1024;
    public static final int MAX_RESULT_BYTES = 32 * 1024;
    private static final int MAX_FRAME_BYTES = MAX_COMMAND_BYTES + 4 * ProtocolText.MAX_BYTES + 64;
    public static final byte VERSION = 4;

    public static byte[] encodeRequest(WriteRequest request) {
        byte[] cluster = ProtocolText.encode(request.clusterId().value());
        byte[] group = ProtocolText.encode(request.groupId().value());
        byte[] host = ProtocolText.encode(request.replyEndpoint().host());
        byte[] payload = request.commandPayload();
        if (payload.length > MAX_COMMAND_BYTES) {
            throw new IllegalArgumentException("Command payload exceeds 32 KiB");
        }
        ByteBuffer bytes =
                BinaryWriter.allocate(
                        1
                                + Long.BYTES
                                + Integer.BYTES * 5
                                + cluster.length
                                + group.length
                                + host.length
                                + payload.length);
        bytes.put(VERSION).putLong(request.requestId());
        BinaryWriter.putBytes(bytes, cluster);
        BinaryWriter.putBytes(bytes, group);
        BinaryWriter.putBytes(bytes, host);
        bytes.putInt(request.replyEndpoint().port());
        BinaryWriter.putBytes(bytes, payload);
        return bytes.array();
    }

    public static WriteRequest decodeRequest(byte[] encoded) {
        ByteBuffer bytes = source(encoded);
        try {
            requireVersion(bytes);
            long requestId = bytes.getLong();
            ClusterId cluster = new ClusterId(ProtocolText.read(bytes));
            GroupId group = new GroupId(ProtocolText.read(bytes));
            String host = ProtocolText.read(bytes);
            int port = bytes.getInt();
            byte[] payload = BinaryReader.readBytes(bytes, MAX_COMMAND_BYTES);
            BinaryReader.requireEnd(bytes);
            return new WriteRequest(requestId, cluster, group, new Endpoint(host, port), payload);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated write request", exception);
        }
    }

    public static byte[] encodeResponse(WriteResponse response) {
        byte[] body = response.body();
        byte[] hint =
                response.leaderHint() == null
                        ? new byte[0]
                        : ProtocolText.encode(response.leaderHint().value());
        ByteBuffer bytes = BinaryWriter.allocate(2 + Long.BYTES * 3 + Integer.BYTES * 2 + hint.length + body.length);
        bytes.put(VERSION)
                .put((byte) response.status().code())
                .putLong(response.requestId())
                .putLong(response.logIndex())
                .putLong(response.term());
        BinaryWriter.putBytes(bytes, hint);
        BinaryWriter.putBytes(bytes, body);
        return bytes.array();
    }

    public static WriteResponse decodeResponse(byte[] encoded) {
        ByteBuffer bytes = source(encoded);
        try {
            requireVersion(bytes);
            WriteStatus status = WriteStatus.fromCode(Byte.toUnsignedInt(bytes.get()));
            long requestId = bytes.getLong();
            long index = bytes.getLong();
            long term = bytes.getLong();
            String hint = ProtocolText.read(bytes);
            byte[] body = BinaryReader.readBytes(bytes, MAX_RESULT_BYTES);
            BinaryReader.requireEnd(bytes);
            return new WriteResponse(
                    requestId, status, hint.isEmpty() ? null : new NodeId(hint), index, term, body);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated write response", exception);
        }
    }

    private static ByteBuffer source(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("write frame size");
        }
        return BinaryReader.wrap(encoded, MAX_FRAME_BYTES);
    }

    private static void requireVersion(ByteBuffer bytes) {
        if (bytes.get() != VERSION) {
            throw new IllegalArgumentException("write RPC version");
        }
    }
}
