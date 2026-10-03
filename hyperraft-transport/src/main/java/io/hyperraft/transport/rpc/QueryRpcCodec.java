package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Bounded Query envelope on the existing Client Aeron streams. */
public final class QueryRpcCodec {
    public static final byte VERSION = 2;
    public static final int MAX_PAYLOAD_BYTES = 32 * 1024;
    private static final int MAX_ID_BYTES = 1024;
    private static final int MAX_FRAME_BYTES = MAX_PAYLOAD_BYTES + 4 * MAX_ID_BYTES + 64;

    private QueryRpcCodec() { }

    public static byte[] encodeRequest(QueryRequest request) {
        byte[] cluster = utf8(request.clusterId().value());
        byte[] group = utf8(request.groupId().value());
        byte[] host = utf8(request.replyEndpoint().host());
        byte[] payload = request.queryPayload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query payload exceeds 32 KiB");
        }
        ByteBuffer out = ByteBuffer.allocate(1 + Long.BYTES * 2 + Integer.BYTES * 5
                + 1 + cluster.length + group.length + host.length + payload.length)
                .order(ByteOrder.BIG_ENDIAN);
        out.put(VERSION).putLong(request.requestId());
        put(out, cluster);
        put(out, group);
        put(out, host);
        out.putInt(request.replyEndpoint().port());
        out.put((byte) request.consistency().ordinal());
        out.putLong(request.timeoutNanos());
        put(out, payload);
        return out.array();
    }

    public static QueryRequest decodeRequest(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            version(in);
            long id = in.getLong();
            ClusterId cluster = new ClusterId(readString(in));
            GroupId group = new GroupId(readString(in));
            Endpoint reply = new Endpoint(readString(in), in.getInt());
            int policy = Byte.toUnsignedInt(in.get());
            if (policy >= ReadConsistency.values().length) {
                throw new IllegalArgumentException("ReadConsistency");
            }
            long timeoutNanos = in.getLong();
            byte[] payload = read(in, MAX_PAYLOAD_BYTES);
            end(in);
            return new QueryRequest(id, cluster, group, reply,
                    ReadConsistency.values()[policy], timeoutNanos, payload);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Query request", failure);
        }
    }

    public static byte[] encodeResponse(QueryResponse response) {
        byte[] hint = response.leaderHint() == null ? new byte[0]
                : utf8(response.leaderHint().value());
        byte[] payload = response.resultPayload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query result exceeds 32 KiB");
        }
        ByteBuffer out = ByteBuffer.allocate(2 + Long.BYTES + Integer.BYTES * 2
                + hint.length + payload.length).order(ByteOrder.BIG_ENDIAN);
        out.put(VERSION).put((byte) response.status().code()).putLong(response.requestId());
        put(out, hint);
        put(out, payload);
        return out.array();
    }

    public static QueryResponse decodeResponse(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            version(in);
            QueryStatus status = QueryStatus.fromCode(Byte.toUnsignedInt(in.get()));
            long id = in.getLong();
            String hint = readString(in);
            byte[] payload = read(in, MAX_PAYLOAD_BYTES);
            end(in);
            return new QueryResponse(id, status,
                    hint.isEmpty() ? null : new NodeId(hint), payload);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Query response", failure);
        }
    }

    private static ByteBuffer source(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Query frame size");
        }
        return ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
    }

    private static void version(ByteBuffer in) {
        if (in.get() != VERSION) throw new IllegalArgumentException("Query RPC version");
    }

    private static void end(ByteBuffer in) {
        if (in.hasRemaining()) throw new IllegalArgumentException("trailing Query frame bytes");
    }

    private static byte[] utf8(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 1 || bytes.length > MAX_ID_BYTES) {
            throw new IllegalArgumentException("Query identity size");
        }
        return bytes;
    }

    private static void put(ByteBuffer out, byte[] bytes) {
        out.putInt(bytes.length).put(bytes);
    }

    private static String readString(ByteBuffer in) {
        return new String(read(in, MAX_ID_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] read(ByteBuffer in, int limit) {
        int length = in.getInt();
        if (length < 0 || length > limit || length > in.remaining()) {
            throw new IllegalArgumentException("invalid Query field length");
        }
        byte[] bytes = new byte[length];
        in.get(bytes);
        return bytes;
    }
}
