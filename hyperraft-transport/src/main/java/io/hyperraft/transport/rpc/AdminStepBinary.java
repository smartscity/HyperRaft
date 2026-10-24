package io.hyperraft.transport.rpc;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.leadership.*;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Fixed-order v7 step identity and precondition encoding, independent of disk formats.
 */
final class AdminStepBinary {
    private AdminStepBinary() {}

    static void ticket(ByteBuffer out, AdminStepTicket ticket) {
        uuid(out, ticket.authorityId());
        uuid(out, ticket.operationId());
        uuid(out, ticket.stepId());
        digest(out, ticket.inputDigest());
        text(out, ticket.clusterId().value());
        text(out, ticket.groupId().value());
        text(out, ticket.issuerNodeId().value());
        uuid(out, ticket.issuerIncarnation());
        out.putLong(ticket.issuerSequence());
        out.put((byte) ticket.action().code());
        versions(out, ticket.expectedVersions());
    }

    static AdminStepTicket ticket(ByteBuffer in) {
        UUID authority = uuid(in);
        UUID operation = uuid(in);
        UUID step = uuid(in);
        String digest = digest(in);
        ClusterId cluster = new ClusterId(ProtocolText.read(in));
        GroupId group = new GroupId(ProtocolText.read(in));
        NodeId node = new NodeId(ProtocolText.read(in));
        UUID incarnation = uuid(in);
        long sequence = in.getLong();
        var action = action(in.get());
        return new AdminStepTicket(authority, operation, step, digest, cluster, group, node,
                incarnation, sequence, action, versions(in, action));
    }

    static void versions(ByteBuffer out, AdminStepVersions versions) {
        switch (versions) {
            case AdminStepVersions.Membership membership -> {
                out.putLong(membership.term()).putLong(membership.configurationLogIndex());
                digest(out, membership.membershipDigest());
                out.put((byte) (membership.targetIncarnation() == null ? 0 : 1));
                if (membership.targetIncarnation() != null) {
                    uuid(out, membership.targetIncarnation().value());
                }
            }
            case AdminStepVersions.Hosting hosting -> {
                uuid(out, hosting.version().catalogEpoch());
                out.putLong(hosting.version().catalogRevision());
                out.put(switch (hosting.state()) {
                    case ABSENT -> (byte) 1;
                    case HOSTED -> (byte) 2;
                    case TOMBSTONED -> (byte) 3;
                    case CLEANED -> (byte) 4;
                });
            }
        }
    }

    static AdminStepVersions versions(ByteBuffer in, AdminStepAction action) {
        if (action == AdminStepAction.MEMBERSHIP) {
            long term = in.getLong();
            long index = in.getLong();
            String digest = digest(in);
            var target = BinaryReader.readBoolean(in) ? new ReplicaIncarnation(uuid(in)) : null;
            return new AdminStepVersions.Membership(term, index, digest, target);
        }
        var version = new HostingVersion(uuid(in), in.getLong());
        var state = switch (in.get()) {
            case 1 -> HostingState.ABSENT;
            case 2 -> HostingState.HOSTED;
            case 3 -> HostingState.TOMBSTONED;
            case 4 -> HostingState.CLEANED;
            default -> throw new IllegalArgumentException("unknown hosting state");
        };
        return new AdminStepVersions.Hosting(version, state);
    }

    static AdminStepAction action(byte code) {
        return AdminStepAction.fromCode(Byte.toUnsignedInt(code));
    }

    static void confirmation(ByteBuffer out, LeadershipConfirmation proof) {
        text(out, proof.clusterId().value());
        text(out, proof.groupId().value());
        text(out, proof.leaderId().value());
        uuid(out, proof.incarnation().value());
        out.putLong(proof.term()).putLong(proof.configurationLogIndex());
        digest(out, proof.configurationDigest());
        out.putLong(proof.readIndex());
        uuid(out, proof.nonce());
    }

    static LeadershipConfirmation confirmation(ByteBuffer in) {
        return new LeadershipConfirmation(new ClusterId(ProtocolText.read(in)),
                new GroupId(ProtocolText.read(in)), new NodeId(ProtocolText.read(in)),
                new ReplicaIncarnation(uuid(in)), in.getLong(), in.getLong(), digest(in), in.getLong(), uuid(in));
    }

    static void uuid(ByteBuffer out, UUID value) {
        out.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    static UUID uuid(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    static void text(ByteBuffer out, String value) {
        BinaryWriter.putBytes(out, ProtocolText.encode(value));
    }

    static void digest(ByteBuffer out, String value) {
        out.put(HexFormat.of().parseHex(value));
    }

    static String digest(ByteBuffer in) {
        byte[] bytes = new byte[32];
        in.get(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
