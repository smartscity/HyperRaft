package io.hyperraft.transport.rpc;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;
import io.hyperraft.transport.codec.TransferTicketCodec;
import java.nio.ByteBuffer;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Owns Admin v6 command kinds 11–19 and result kinds 6–9.
 */
final class AdminTransferCodec {
    private AdminTransferCodec() {}

    static void write(ByteBuffer out, AdminTransferCommand command) {
        switch (command) {
            case AdminTransferCommand.Prepare prepare -> {
                out.put((byte) 11);
                uuid(out, prepare.intent().operationId());
                text(out, prepare.intent().targetNodeId().value());
                uuid(out, prepare.intent().targetIncarnation().value());
                digest(out, prepare.intent().inputDigest());
                out.putLong(prepare.remainingBudget());
            }
            case AdminTransferCommand.Start start -> {
                out.put((byte) 12);
                TransferTicketCodec.write(out, start.ticket());
                out.putLong(start.remainingBudget());
            }
            case AdminTransferCommand.Inspect inspect -> {
                out.put((byte) 13);
                TransferTicketCodec.write(out, inspect.ticket());
            }
            case AdminTransferCommand.RetireSource retire -> {
                out.put((byte) 14);
                TransferTicketCodec.write(out, retire.ticket());
                uuid(out, retire.recoveryAttemptId());
                uuid(out, retire.nonce());
            }
            case AdminTransferCommand.RetireTarget retire -> {
                out.put((byte) 15);
                TransferTicketCodec.write(out, retire.ticket());
                uuid(out, retire.recoveryAttemptId());
                uuid(out, retire.nonce());
            }
            case AdminTransferCommand.Confirm confirm -> {
                out.put((byte) 16);
                uuid(out, confirm.nonce());
                out.putLong(confirm.minTermExclusive());
                out.put((byte) (confirm.configurationLogIndex() == null ? 0 : 1));
                if (confirm.configurationLogIndex() != null) {
                    out.putLong(confirm.configurationLogIndex());
                    digest(out, confirm.configurationDigest());
                }
                out.putLong(confirm.remainingBudget());
            }
            case AdminTransferCommand.PrepareRevalidation prepare -> {
                out.put((byte) 17);
                TransferTicketCodec.write(out, prepare.original());
                uuid(out, prepare.recoveryAttemptId());
                out.putLong(prepare.remainingBudget());
            }
            case AdminTransferCommand.Revalidate revalidate -> {
                out.put((byte) 18);
                TransferTicketCodec.write(out, revalidate.ticket());
                out.putLong(revalidate.remainingBudget());
            }
            case AdminTransferCommand.InstallProof install -> {
                out.put((byte) 19);
                AdminObservationCodec.write(out, install.proof());
            }
        }
    }

    static AdminTransferCommand read(ByteBuffer in, int kind) {
        return switch (kind) {
            case 11 -> new AdminTransferCommand.Prepare(new TransferIntent(uuid(in),
                    new NodeId(ProtocolText.read(in)), new ReplicaIncarnation(uuid(in)),
                    digest(in), TransferPurpose.TRANSFER, null), in.getLong());
            case 12 -> new AdminTransferCommand.Start(TransferTicketCodec.read(in), in.getLong());
            case 13 -> new AdminTransferCommand.Inspect(TransferTicketCodec.read(in));
            case 14 -> new AdminTransferCommand.RetireSource(TransferTicketCodec.read(in), uuid(in), uuid(in));
            case 15 -> new AdminTransferCommand.RetireTarget(TransferTicketCodec.read(in), uuid(in), uuid(in));
            case 16 -> {
                UUID nonce = uuid(in);
                long term = in.getLong();
                boolean present = BinaryReader.readBoolean(in);
                Long index = present ? in.getLong() : null;
                String digest = present ? digest(in) : null;
                yield new AdminTransferCommand.Confirm(nonce, term, index, digest, in.getLong());
            }
            case 17 -> new AdminTransferCommand.PrepareRevalidation(
                    TransferTicketCodec.read(in), uuid(in), in.getLong());
            case 18 -> new AdminTransferCommand.Revalidate(TransferTicketCodec.read(in), in.getLong());
            case 19 -> new AdminTransferCommand.InstallProof(
                    AdminObservationCodec.read(in, TransferRetirementProof.class));
            default -> throw new IllegalArgumentException("unknown transfer command");
        };
    }

    static void writeResult(ByteBuffer out, AdminTransferPayload payload) {
        switch (payload) {
            case AdminTransferPayload.Prepared prepared -> {
                out.put((byte) 6);
                TransferTicketCodec.write(out, prepared.ticket());
            }
            case AdminTransferPayload.Observed observed -> {
                out.put((byte) 7);
                AdminObservationCodec.write(out, observed.observation());
            }
            case AdminTransferPayload.Retired retired -> {
                out.put((byte) 8);
                AdminObservationCodec.write(out, retired.receipt());
            }
            case AdminTransferPayload.Confirmed confirmed -> {
                out.put((byte) 9);
                AdminObservationCodec.write(out, confirmed.confirmation());
            }
        }
    }

    static AdminTransferPayload readResult(ByteBuffer in, int kind) {
        return switch (kind) {
            case 6 -> new AdminTransferPayload.Prepared(TransferTicketCodec.read(in));
            case 7 -> new AdminTransferPayload.Observed(AdminObservationCodec.read(
                    in, io.hyperraft.core.leadership.TransferObservation.class));
            case 8 -> new AdminTransferPayload.Retired(AdminObservationCodec.read(
                    in, io.hyperraft.core.leadership.TransferReceipt.class));
            case 9 -> new AdminTransferPayload.Confirmed(AdminObservationCodec.read(
                    in, io.hyperraft.core.leadership.LeadershipConfirmation.class));
            default -> throw new IllegalArgumentException("unknown transfer result");
        };
    }

    private static void uuid(ByteBuffer out, UUID value) {
        out.putLong(value.getMostSignificantBits()).putLong(value.getLeastSignificantBits());
    }

    private static UUID uuid(ByteBuffer in) {
        return new UUID(in.getLong(), in.getLong());
    }

    private static void text(ByteBuffer out, String value) {
        BinaryWriter.putBytes(out, ProtocolText.encode(value));
    }

    private static void digest(ByteBuffer out, String value) {
        out.put(HexFormat.of().parseHex(value));
    }

    private static String digest(ByteBuffer in) {
        byte[] bytes = new byte[32];
        in.get(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
