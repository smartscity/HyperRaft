package io.hyperraft.transport.rpc;

import static io.hyperraft.transport.rpc.AdminStepBinary.*;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.transport.codec.ProtocolText;
import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * Owns Admin v7 command kinds 20–24 and result kinds 10–13.
 */
final class AdminGovernanceCodec {
    private AdminGovernanceCodec() {}

    static void write(ByteBuffer out, AdminGovernanceCommand command) {
        switch (command) {
            case AdminGovernanceCommand.Observe observe -> {
                out.put((byte) 20);
                uuid(out, observe.nonce());
                out.putLong(observe.remainingBudget());
            }
            case AdminGovernanceCommand.Prepare prepare -> {
                out.put((byte) 21);
                var intent = prepare.intent();
                uuid(out, intent.authorityId());
                uuid(out, intent.operationId());
                uuid(out, intent.stepId());
                digest(out, intent.inputDigest());
                out.put((byte) intent.action().code());
                text(out, intent.issuerNodeId().value());
                uuid(out, intent.issuerIncarnation());
                versions(out, intent.expectedVersions());
                input(out, intent.actionInput());
                out.putLong(prepare.remainingBudget());
            }
            case AdminGovernanceCommand.Start start -> {
                out.put((byte) 22);
                ticket(out, start.ticket());
                out.putLong(start.remainingBudget());
            }
            case AdminGovernanceCommand.Inspect inspect -> {
                out.put((byte) 23);
                ticket(out, inspect.ticket());
                uuid(out, inspect.nonce());
                out.putLong(inspect.remainingBudget());
            }
            case AdminGovernanceCommand.Retire retire -> {
                out.put((byte) 24);
                ticket(out, retire.ticket());
                uuid(out, retire.recoveryAttemptId());
                uuid(out, retire.nonce());
                out.putLong(retire.remainingBudget());
            }
        }
    }

    static AdminGovernanceCommand read(ByteBuffer in, int kind, ClusterId cluster, GroupId group) {
        return switch (kind) {
            case 20 -> new AdminGovernanceCommand.Observe(uuid(in), in.getLong());
            case 21 -> {
                UUID authority = uuid(in);
                UUID operation = uuid(in);
                UUID step = uuid(in);
                String digest = digest(in);
                var action = action(in.get());
                var issuer = new NodeId(ProtocolText.read(in));
                var incarnation = uuid(in);
                var expected = versions(in, action);
                var intent = new AdminStepIntent(authority, operation, step, cluster, group,
                        issuer, incarnation, expected, input(in, action));
                if (!intent.inputDigest().equals(digest)) {
                    throw new IllegalArgumentException("governed input digest mismatch");
                }
                yield new AdminGovernanceCommand.Prepare(intent, in.getLong());
            }
            case 22 -> new AdminGovernanceCommand.Start(ticket(in), in.getLong());
            case 23 -> new AdminGovernanceCommand.Inspect(ticket(in), uuid(in), in.getLong());
            case 24 -> new AdminGovernanceCommand.Retire(ticket(in), uuid(in), uuid(in), in.getLong());
            default -> throw new IllegalArgumentException("unknown governed command");
        };
    }

    static void writeResult(ByteBuffer out, AdminGovernancePayload payload) {
        switch (payload) {
            case AdminGovernancePayload.Observed observed -> {
                out.put((byte) 10);
                AdminObservationCodec.write(out, observed.observation());
            }
            case AdminGovernancePayload.Prepared prepared -> {
                out.put((byte) 11);
                AdminObservationCodec.write(out, prepared.ticket());
            }
            case AdminGovernancePayload.Inspected inspected -> {
                out.put((byte) 12);
                AdminObservationCodec.write(out, inspected.observation());
            }
            case AdminGovernancePayload.Retired retired -> {
                out.put((byte) 13);
                AdminObservationCodec.write(out, retired.retirement());
            }
        }
    }

    static AdminGovernancePayload readResult(ByteBuffer in, int kind) {
        return switch (kind) {
            case 10 -> new AdminGovernancePayload.Observed(AdminObservationCodec.read(in, GovernanceObservation.class));
            case 11 -> new AdminGovernancePayload.Prepared(AdminObservationCodec.read(in, AdminStepTicket.class));
            case 12 -> new AdminGovernancePayload.Inspected(AdminObservationCodec.read(in, AdminStepObservation.class));
            case 13 -> new AdminGovernancePayload.Retired(AdminObservationCodec.read(in, AdminStepRetirement.class));
            default -> throw new IllegalArgumentException("unknown governed result");
        };
    }

    private static void input(ByteBuffer out, AdminStepInput input) {
        switch (input) {
            case AdminStepInput.Membership membership -> {
                out.put(AdminRpcCodec.actionCode(AdminCommand.ChangeMembership.Action.valueOf(
                        membership.change().name())));
                text(out, membership.target().value());
                out.put((byte) (membership.source() == null ? 0 : 1));
                if (membership.source() != null) {
                    text(out, membership.source().value());
                }
                out.put((byte) (membership.retainSourceAsLearner() ? 1 : 0));
            }
            case AdminStepInput.Ensure ensure -> {
                AdminRpcCodec.putConfig(out, ensure.seed());
                out.putLong(ensure.admissionAfterConfigurationIndex());
            }
            case AdminStepInput.Destroy destroy -> {
                AdminRpcCodec.putRemoval(out, destroy.removal());
                confirmation(out, destroy.confirmation());
            }
        }
    }

    private static AdminStepInput input(ByteBuffer in, AdminStepAction action) {
        return switch (action) {
            case MEMBERSHIP -> new AdminStepInput.Membership(AdminStepInput.Change.valueOf(
                    AdminRpcCodec.readAction(in.get()).name()), new NodeId(ProtocolText.read(in)),
                    BinaryReader.readBoolean(in) ? new NodeId(ProtocolText.read(in)) : null,
                    BinaryReader.readBoolean(in));
            case ENSURE_REPLICA -> new AdminStepInput.Ensure(AdminRpcCodec.readConfig(in), in.getLong());
            case DESTROY_REPLICA -> new AdminStepInput.Destroy(AdminRpcCodec.readRemoval(in), confirmation(in));
        };
    }
}
