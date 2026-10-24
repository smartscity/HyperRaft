package io.hyperraft.transport.codec;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.tools.binary.BinaryWriter;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Encodes the fixed ticket fields shared by Admin v6 and Peer v2.
 *
 * <p>The enclosing codec bounds the frame and checks complete consumption.
 * Identity strings use the existing bounded UTF-8 encoding; UUIDs and digests
 * have fixed widths. Enum ordinals are never part of the wire contract.
 */
public final class TransferTicketCodec {
    private TransferTicketCodec() {}

    /**
     * Writes one ticket in the owning wire document's field order.
     */
    public static void write(ByteBuffer out, TransferTicket ticket) {
        uuid(out, ticket.operationId());
        text(out, ticket.clusterId().value());
        text(out, ticket.groupId().value());
        text(out, ticket.sourceNodeId().value());
        uuid(out, ticket.sourceIncarnation().value());
        out.putLong(ticket.sourceTerm()).putLong(ticket.sequence());
        text(out, ticket.targetNodeId().value());
        uuid(out, ticket.targetIncarnation().value());
        out.putLong(ticket.configurationLogIndex());
        out.put(HexFormat.of().parseHex(ticket.configurationDigest()));
        out.put(HexFormat.of().parseHex(ticket.inputDigest()));
        out.put(ticket.purpose() == TransferPurpose.TRANSFER ? (byte) 1 : (byte) 2);
        out.put(ticket.recoveryAttemptId() == null ? (byte) 0 : (byte) 1);
        if (ticket.recoveryAttemptId() != null) {
            uuid(out, ticket.recoveryAttemptId());
        }
    }

    /**
     * Reads and validates one ticket, including purpose and lifetime constraints.
     */
    public static TransferTicket read(ByteBuffer in) {
        UUID operation = uuid(in);
        var cluster = new ClusterId(ProtocolText.read(in));
        var group = new GroupId(ProtocolText.read(in));
        var source = new NodeId(ProtocolText.read(in));
        var sourceIncarnation = new ReplicaIncarnation(uuid(in));
        long term = in.getLong();
        long sequence = in.getLong();
        var target = new NodeId(ProtocolText.read(in));
        var targetIncarnation = new ReplicaIncarnation(uuid(in));
        long configurationIndex = in.getLong();
        String configurationDigest = digest(in);
        String inputDigest = digest(in);
        TransferPurpose purpose = switch (in.get()) {
            case 1 -> TransferPurpose.TRANSFER;
            case 2 -> TransferPurpose.REVALIDATE_TERM;
            default -> throw new IllegalArgumentException("unsupported transfer purpose");
        };
        UUID recovery = switch (in.get()) {
            case 0 -> null;
            case 1 -> uuid(in);
            default -> throw new IllegalArgumentException("invalid recovery presence");
        };
        return new TransferTicket(operation, cluster, group, source, sourceIncarnation,
                term, sequence, target, targetIncarnation, configurationIndex,
                configurationDigest, inputDigest, purpose, recovery);
    }

    private static void text(ByteBuffer out, String value) {
        BinaryWriter.putBytes(out, ProtocolText.encode(value));
    }

    private static void uuid(ByteBuffer out, UUID value) {
        out.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static UUID uuid(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    private static String digest(ByteBuffer in) {
        byte[] value = new byte[32];
        in.get(value);
        return HexFormat.of().formatHex(value);
    }
}
