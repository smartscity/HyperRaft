package io.hyperraft.transport.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/**
 * Bounded Query envelope on the existing Client Aeron streams.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class QueryRpcCodec {
    public static final byte VERSION = 2;
    public static final int MAX_PAYLOAD_BYTES = 32 * 1024;
    private static final int MAX_FRAME_BYTES = MAX_PAYLOAD_BYTES + 4 * ProtocolText.MAX_BYTES + 64;

    public static byte[] encodeRequest(QueryRequest request) {
        byte[] cluster = ProtocolText.encode(request.clusterId().value());
        byte[] group = ProtocolText.encode(request.groupId().value());
        byte[] host = ProtocolText.encode(request.replyEndpoint().host());
        byte[] payload = request.queryPayload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query payload exceeds 32 KiB");
        }
        ByteBuffer out =
                BinaryWriter.allocate(
                        1
                                + Long.BYTES * 2
                                + Integer.BYTES * 5
                                + 1
                                + cluster.length
                                + group.length
                                + host.length
                                + payload.length);
        out.put(VERSION).putLong(request.requestId());
        BinaryWriter.putBytes(out, cluster);
        BinaryWriter.putBytes(out, group);
        BinaryWriter.putBytes(out, host);
        out.putInt(request.replyEndpoint().port());
        out.put((byte) request.consistency().ordinal());
        out.putLong(request.timeoutNanos());
        BinaryWriter.putBytes(out, payload);
        return out.array();
    }

    public static QueryRequest decodeRequest(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            version(in);
            long id = in.getLong();
            ClusterId cluster = new ClusterId(ProtocolText.read(in));
            GroupId group = new GroupId(ProtocolText.read(in));
            Endpoint reply = new Endpoint(ProtocolText.read(in), in.getInt());
            int policy = Byte.toUnsignedInt(in.get());
            if (policy >= ReadConsistency.values().length) {
                throw new IllegalArgumentException("ReadConsistency");
            }
            long timeoutNanos = in.getLong();
            byte[] payload = BinaryReader.readBytes(in, MAX_PAYLOAD_BYTES);
            end(in);
            return new QueryRequest(
                    id,
                    cluster,
                    group,
                    reply,
                    ReadConsistency.values()[policy],
                    timeoutNanos,
                    payload);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Query request", failure);
        }
    }

    public static byte[] encodeResponse(QueryResponse response) {
        byte[] hint =
                response.leaderHint() == null
                        ? new byte[0]
                        : ProtocolText.encode(response.leaderHint().value());
        byte[] payload = response.resultPayload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Query result exceeds 32 KiB");
        }
        ByteBuffer out =
                BinaryWriter.allocate(
                        2 + Long.BYTES + Integer.BYTES * 2 + hint.length + payload.length);
        out.put(VERSION).put((byte) response.status().code()).putLong(response.requestId());
        BinaryWriter.putBytes(out, hint);
        BinaryWriter.putBytes(out, payload);
        return out.array();
    }

    public static QueryResponse decodeResponse(byte[] encoded) {
        ByteBuffer in = source(encoded);
        try {
            version(in);
            QueryStatus status = QueryStatus.fromCode(Byte.toUnsignedInt(in.get()));
            long id = in.getLong();
            String hint = ProtocolText.read(in);
            byte[] payload = BinaryReader.readBytes(in, MAX_PAYLOAD_BYTES);
            end(in);
            return new QueryResponse(id, status, hint.isEmpty() ? null : new NodeId(hint), payload);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated Query response", failure);
        }
    }

    private static ByteBuffer source(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("Query frame size");
        }
        return BinaryReader.wrap(encoded, MAX_FRAME_BYTES);
    }

    private static void version(ByteBuffer in) {
        if (in.get() != VERSION) {
            throw new IllegalArgumentException("Query RPC version");
        }
    }

    private static void end(ByteBuffer in) {
        if (in.hasRemaining()) {
            throw new IllegalArgumentException("trailing Query frame bytes");
        }
    }
}
