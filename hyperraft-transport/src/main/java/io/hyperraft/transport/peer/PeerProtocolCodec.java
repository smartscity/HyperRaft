package io.hyperraft.transport.peer;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class PeerProtocolCodec {
    private static final byte VERSION = 1;
    private static final int MAX_ID_BYTES = 1024;
    private static final int MAX_PAYLOAD_BYTES = 64 * 1024;

    private PeerProtocolCodec() {
    }

    public static byte[] encode(PeerMessage message) {
        byte[] cluster = utf8(message.clusterId().value());
        byte[] group = utf8(message.groupId().value());
        byte[] source = utf8(message.sourceNodeId().value());
        byte[] payload = message.payload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("peer payload too large");
        }
        ByteBuffer bytes = ByteBuffer.allocate(2 + Long.BYTES
                + Integer.BYTES * 4 + cluster.length + group.length + source.length
                + payload.length).order(ByteOrder.BIG_ENDIAN);
        bytes.put(VERSION).put((byte) message.type().code()).putLong(message.requestId());
        putBytes(bytes, cluster);
        putBytes(bytes, group);
        putBytes(bytes, source);
        putBytes(bytes, payload);
        return bytes.array();
    }

    public static PeerMessage decode(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_PAYLOAD_BYTES + 3 * MAX_ID_BYTES + 26) {
            throw new IllegalArgumentException("peer message size");
        }
        try {
            ByteBuffer bytes = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
            if (bytes.get() != VERSION) {
                throw new IllegalArgumentException("peer protocol version");
            }
            MessageType type = MessageType.fromCode(Byte.toUnsignedInt(bytes.get()));
            long requestId = bytes.getLong();
            ClusterId clusterId = new ClusterId(readString(bytes));
            GroupId groupId = new GroupId(readString(bytes));
            NodeId source = new NodeId(readString(bytes));
            byte[] payload = readBytes(bytes, MAX_PAYLOAD_BYTES);
            if (bytes.hasRemaining()) {
                throw new IllegalArgumentException("trailing peer message bytes");
            }
            return new PeerMessage(type, requestId, clusterId, groupId, source, payload);
        } catch (java.nio.BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated peer message", exception);
        }
    }

    private static byte[] utf8(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > MAX_ID_BYTES) {
            throw new IllegalArgumentException("peer identity size");
        }
        return bytes;
    }

    private static void putBytes(ByteBuffer target, byte[] value) {
        target.putInt(value.length).put(value);
    }

    private static String readString(ByteBuffer source) {
        return new String(readBytes(source, MAX_ID_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(ByteBuffer source, int limit) {
        int length = source.getInt();
        if (length < 0 || length > limit || length > source.remaining()) {
            throw new IllegalArgumentException("invalid peer field length");
        }
        byte[] value = new byte[length];
        source.get(value);
        return value;
    }
}
