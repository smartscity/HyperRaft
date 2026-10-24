package io.hyperraft.transport.peer;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import java.nio.ByteBuffer;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PeerProtocolCodec {
    private static final byte VERSION = 1;
    private static final byte TICKET_VERSION = 2;
    public static final int MAX_PAYLOAD_BYTES = 64 * 1024;
    private static final int MAX_FRAME_BYTES = MAX_PAYLOAD_BYTES + 3 * ProtocolText.MAX_BYTES + 26;

    public static byte[] encode(PeerMessage message) {
        byte[] cluster = ProtocolText.encode(message.clusterId().value());
        byte[] group = ProtocolText.encode(message.groupId().value());
        byte[] source = ProtocolText.encode(message.sourceNodeId().value());
        byte[] payload = message.payload();
        if (payload.length > MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("peer payload too large");
        }
        ByteBuffer bytes =
                BinaryWriter.allocate(
                        2
                                + Long.BYTES
                                + Integer.BYTES * 4
                                + cluster.length
                                + group.length
                                + source.length
                                + payload.length);
        bytes.put(message.type() == MessageType.TIMEOUT_NOW ? TICKET_VERSION : VERSION)
                .put((byte) message.type().code()).putLong(message.requestId());
        BinaryWriter.putBytes(bytes, cluster);
        BinaryWriter.putBytes(bytes, group);
        BinaryWriter.putBytes(bytes, source);
        BinaryWriter.putBytes(bytes, payload);
        return bytes.array();
    }

    public static PeerMessage decode(byte[] encoded) {
        if (encoded == null || encoded.length > MAX_FRAME_BYTES) {
            throw new IllegalArgumentException("peer message size");
        }
        try {
            ByteBuffer bytes = BinaryReader.wrap(encoded, MAX_FRAME_BYTES);
            byte version = bytes.get();
            if (version != VERSION && version != TICKET_VERSION) {
                throw new IllegalArgumentException("peer protocol version");
            }
            MessageType type = MessageType.fromCode(Byte.toUnsignedInt(bytes.get()));
            if (version == VERSION && type == MessageType.TIMEOUT_NOW) {
                throw new IllegalArgumentException("unbound TimeoutNow requires protocol upgrade");
            }
            long requestId = bytes.getLong();
            ClusterId clusterId = new ClusterId(ProtocolText.read(bytes));
            GroupId groupId = new GroupId(ProtocolText.read(bytes));
            NodeId source = new NodeId(ProtocolText.read(bytes));
            byte[] payload = BinaryReader.readBytes(bytes, MAX_PAYLOAD_BYTES);
            if (bytes.hasRemaining()) {
                throw new IllegalArgumentException("trailing peer message bytes");
            }
            return new PeerMessage(type, requestId, clusterId, groupId, source, payload);
        } catch (java.nio.BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated peer message", exception);
        }
    }
}
