package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Bounded wire envelope. Command payload remains opaque at this boundary. */
public final class WriteRpcCodec {
    public static final int MAX_COMMAND_BYTES = 32 * 1024;
    private static final int MAX_ID_BYTES = 1024;
    private static final int MAX_FRAME_BYTES = MAX_COMMAND_BYTES + 4 * MAX_ID_BYTES + 64;
    private static final byte VERSION = 1;

    private WriteRpcCodec() {
    }

    public static byte[] encodeRequest(WriteRequest request) {
        byte[] cluster = utf8(request.clusterId().value());
        byte[] group = utf8(request.groupId().value());
        byte[] host = utf8(request.replyEndpoint().host());
        byte[] payload = request.commandPayload();
        if (payload.length > MAX_COMMAND_BYTES) {
            throw new IllegalArgumentException("Command payload exceeds 32 KiB");
        }
        ByteBuffer bytes = ByteBuffer.allocate(1 + Long.BYTES + Integer.BYTES * 5
                + cluster.length + group.length + host.length + payload.length)
                .order(ByteOrder.BIG_ENDIAN);
        bytes.put(VERSION).putLong(request.requestId());
        put(bytes, cluster);
        put(bytes, group);
        put(bytes, host);
        bytes.putInt(request.replyEndpoint().port());
        put(bytes, payload);
        return bytes.array();
    }

    public static WriteRequest decodeRequest(byte[] encoded) {
        ByteBuffer bytes = source(encoded);
        try {
            requireVersion(bytes);
            long requestId = bytes.getLong();
            ClusterId cluster = new ClusterId(readString(bytes));
            GroupId group = new GroupId(readString(bytes));
            String host = readString(bytes);
            int port = bytes.getInt();
            byte[] payload = read(bytes, MAX_COMMAND_BYTES);
            requireEnd(bytes);
            return new WriteRequest(requestId, cluster, group,
                    new Endpoint(host, port), payload);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated write request", exception);
        }
    }

    public static byte[] encodeResponse(WriteResponse response) {
        byte[] hint = response.leaderHint() == null ? new byte[0]
                : utf8(response.leaderHint().value());
        ByteBuffer bytes = ByteBuffer.allocate(2 + Long.BYTES * 3
                + Integer.BYTES + hint.length).order(ByteOrder.BIG_ENDIAN);
        bytes.put(VERSION).put((byte) response.status().code())
                .putLong(response.requestId()).putLong(response.logIndex())
                .putLong(response.term());
        put(bytes, hint);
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
            String hint = readString(bytes);
            requireEnd(bytes);
            return new WriteResponse(requestId, status,
                    hint.isEmpty() ? null : new NodeId(hint), index, term);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated write response", exception);
        }
    }

    private static ByteBuffer source(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("write frame size");
        }
        return ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
    }

    private static void requireVersion(ByteBuffer bytes) {
        if (bytes.get() != VERSION) throw new IllegalArgumentException("write RPC version");
    }

    private static void requireEnd(ByteBuffer bytes) {
        if (bytes.hasRemaining()) throw new IllegalArgumentException("trailing write frame bytes");
    }

    private static byte[] utf8(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > MAX_ID_BYTES) {
            throw new IllegalArgumentException("write identity size");
        }
        return bytes;
    }

    private static void put(ByteBuffer target, byte[] value) {
        target.putInt(value.length).put(value);
    }

    private static String readString(ByteBuffer source) {
        return new String(read(source, MAX_ID_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] read(ByteBuffer source, int limit) {
        int length = source.getInt();
        if (length < 0 || length > limit || length > source.remaining()) {
            throw new IllegalArgumentException("invalid write field length");
        }
        byte[] value = new byte[length];
        source.get(value);
        return value;
    }
}
