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
        Objects.requireNonNull(message, "message");
        return prepare(new PeerHeader(message.type(), message.requestId(), message.clusterId(),
                message.groupId(), message.sourceNodeId()), new MessagePayload(message));
    }

    /**
     * Prepares the unchanged envelope around an immutable caller-target payload.
     *
     * <p>The caller must honor {@link PayloadEncoding}'s immutable ownership contract
     * until the accepted send becomes terminal. This method allocates no payload array.
     */
    public static Encoding prepare(PeerHeader header, PayloadEncoding payload) {
        return new Encoding(Objects.requireNonNull(header, "header"),
                Objects.requireNonNull(payload, "payload"));
    }

    /**
     * An immutable encoding plan shared by heap encoding and direct publication.
     */
    public static final class Encoding {
        private final PeerHeader header;
        private final PayloadEncoding payload;
        private final byte[] cluster;
        private final byte[] group;
        private final byte[] source;
        private final int length;
        private final int payloadLength;

        private Encoding(PeerHeader header, PayloadEncoding payload) {
            this.header = header;
            this.payload = payload;
            cluster = ProtocolText.encode(header.clusterId().value());
            group = ProtocolText.encode(header.groupId().value());
            source = ProtocolText.encode(header.sourceNodeId().value());
            payloadLength = payload.length();
            if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("peer payload too large");
            }
            length = 26 + cluster.length + group.length + source.length + payloadLength;
        }

        /**
         * Returns immutable correlation fields without materializing payload bytes.
         */
        public PeerHeader header() {
            return header;
        }

        /**
         * Materializes the original defensive message for a legacy provider.
         */
        public PeerMessage toMessage() {
            ByteBuffer bytes = ByteBuffer.allocate(payloadLength);
            writePayload(bytes);
            return new PeerMessage(header.type(), header.requestId(), header.clusterId(),
                    header.groupId(), header.sourceNodeId(), bytes.array());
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
                destination.put(header.type() == MessageType.TIMEOUT_NOW ? TICKET_VERSION : VERSION)
                        .put((byte) header.type().code()).putLong(header.requestId());
                BinaryWriter.putBytes(destination, cluster);
                BinaryWriter.putBytes(destination, group);
                BinaryWriter.putBytes(destination, source);
                destination.putInt(payloadLength);
                writePayload(destination);
            } finally {
                destination.order(order);
            }
        }

        private void writePayload(ByteBuffer destination) {
            ByteBuffer region = destination.slice(destination.position(), payloadLength)
                    .order(ByteOrder.BIG_ENDIAN);
            payload.writeTo(region);
            if (region.position() != payloadLength || region.limit() != payloadLength) {
                throw new IllegalArgumentException("peer payload encoded length mismatch");
            }
            destination.position(destination.position() + payloadLength);
        }
    }

    /**
     * Adapts the original message's already-owned immutable payload.
     */
    private record MessagePayload(PeerMessage message) implements PayloadEncoding {
        @Override
        public int length() {
            return message.payloadLength();
        }

        @Override
        public void writeTo(ByteBuffer destination) {
            message.writePayloadTo(destination);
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
