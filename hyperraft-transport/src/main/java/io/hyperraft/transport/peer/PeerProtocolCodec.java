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
import java.nio.ByteOrder;
import java.util.Objects;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PeerProtocolCodec {
    private static final byte VERSION = 1;
    private static final byte TICKET_VERSION = 2;
    public static final int MAX_PAYLOAD_BYTES = 64 * 1024;
    public static final int MAX_FRAME_BYTES = MAX_PAYLOAD_BYTES + 3 * ProtocolText.MAX_BYTES + 26;

    public static byte[] encode(PeerMessage message) {
        Encoding encoding = prepare(message);
        ByteBuffer bytes = BinaryWriter.allocate(encoding.length());
        encoding.writeTo(bytes);
        return bytes.array();
    }

    /**
     * Prepares the existing envelope for writing into transport-owned storage.
     *
     * <p>The plan retains an immutable message and owns encoded identity fields.
     * It exposes no payload array and is safe to retain across publication retries.
     */
    public static Encoding prepare(PeerMessage message) {
        return new Encoding(Objects.requireNonNull(message, "message"));
    }

    /**
     * An immutable encoding plan shared by heap encoding and direct publication.
     */
    public static final class Encoding {
        private final PeerMessage message;
        private final byte[] cluster;
        private final byte[] group;
        private final byte[] source;
        private final int length;

        private Encoding(PeerMessage message) {
            this.message = message;
            cluster = ProtocolText.encode(message.clusterId().value());
            group = ProtocolText.encode(message.groupId().value());
            source = ProtocolText.encode(message.sourceNodeId().value());
            if (message.payloadLength() > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("peer payload too large");
            }
            length = 26 + cluster.length + group.length + source.length + message.payloadLength();
        }

        /**
         * Returns the exact encoded frame length, including identities and payload.
         */
        public int length() {
            return length;
        }

        /**
         * Writes exactly one frame at the destination's current position.
         *
         * <p>The position advances by {@link #length()}; the original byte order is
         * restored. Insufficient space is rejected before any bytes are changed.
         */
        public void writeTo(ByteBuffer destination) {
            if (destination.remaining() < length) {
                throw new IllegalArgumentException("peer frame destination too small");
            }
            ByteOrder order = destination.order();
            try {
                destination.order(ByteOrder.BIG_ENDIAN);
                destination.put(message.type() == MessageType.TIMEOUT_NOW ? TICKET_VERSION : VERSION)
                        .put((byte) message.type().code()).putLong(message.requestId());
                BinaryWriter.putBytes(destination, cluster);
                BinaryWriter.putBytes(destination, group);
                BinaryWriter.putBytes(destination, source);
                destination.putInt(message.payloadLength());
                message.writePayloadTo(destination);
            } finally {
                destination.order(order);
            }
        }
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
