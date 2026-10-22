package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import java.io.IOException;
import java.util.UUID;
import io.hyperraft.core.identity.NodeId;

/**
 * Reserves enough per-record space for two tickets and their eventual retirement proofs.
 *
 * <p>Admission of Start must never consume the space needed to record its safe
 * resolution. The estimate encodes the actual identity strings and a maximal
 * recovery/evidence shape, with additional room for fixed diagnostic enums.
 */
final class TransferRecordCapacity {
    private static final int MARGIN = 512;

    private TransferRecordCapacity() {}

    static void require(LeadershipTransferIntent intent, TransferTicket ticket) {
        try {
            // Any valid future Admin identity has at most 1024 UTF-8 bytes.
            // Quotes/backslashes need the largest JSON expansion (two bytes).
            NodeId largest = new NodeId("\\".repeat(1024));
            UUID recoveryId = UUID.randomUUID();
            var recoveryTicket = new TransferTicket(ticket.operationId(), ticket.clusterId(), ticket.groupId(),
                    ticket.sourceNodeId(), ticket.sourceIncarnation(), ticket.sourceTerm(), Long.MAX_VALUE,
                    ticket.sourceNodeId(), ticket.sourceIncarnation(), ticket.configurationLogIndex(),
                    ticket.configurationDigest(), TransferIntent.digest(ticket.clusterId(), ticket.groupId(),
                    ticket.sourceNodeId(), TransferPurpose.REVALIDATE_TERM),
                    TransferPurpose.REVALIDATE_TERM, recoveryId);
            var confirmation = new LeadershipConfirmation(ticket.clusterId(), ticket.groupId(),
                    largest, ticket.sourceIncarnation(), Long.MAX_VALUE,
                    Long.MAX_VALUE, ticket.configurationDigest(), Long.MAX_VALUE, UUID.randomUUID());
            var fence = new TransferFence(
                    new TransferFence.Receipt(recoveryId, UUID.randomUUID(),
                            TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE),
                    new TransferFence.Receipt(recoveryId, UUID.randomUUID(),
                            TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED), confirmation);
            var recoveryFence = new TransferFence(fence.source(), fence.target(), null);
            var recovery = new TransferRecovery(
                    new TransferRecovery.Election(recoveryTicket,
                            TransferStage.SendState.SENT_OR_UNKNOWN, recoveryFence),
                    new TransferRecovery.Attempt(recoveryId, "a".repeat(64),
                            TransferRecovery.Mode.REVALIDATE_TERM, TransferRecovery.State.FINISHED,
                            "2026-10-21T12:34:56.123456789Z", Long.MAX_VALUE,
                            TransferReason.RECOVERY_TICKET_UNRESOLVED), Long.MAX_VALUE);
            var maximal = intent.toBuilder()
                    .stage(new TransferStage.Finished(ticket, "a".repeat(64),
                            TransferStage.SendState.SENT_OR_UNKNOWN, TransferStage.Result.UNKNOWN_OUTCOME,
                            TransferReason.CAPABILITY_NOT_AVAILABLE))
                    .fence(fence).recovery(recovery).elapsedMillis(Long.MAX_VALUE)
                    .revision(Long.MAX_VALUE).updatedAt("2026-10-21T12:34:56.123456789Z").build();
            if (LeadershipJournalCodec.recordSize(maximal) > LeadershipJournalCodec.MAX_RECORD - MARGIN) {
                throw new TransferControlFailure(TransferReason.BACKPRESSURE);
            }
        } catch (IOException encoding) {
            throw new TransferControlFailure(TransferReason.BACKPRESSURE);
        }
    }

}
