package io.hyperraft.control.leadership;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.security.ControlResource;
import java.time.Instant;
import java.util.UUID;

/**
 * Projects durable control progress without exposing tickets, hashes or executable evidence.
 */
@lombok.Builder(toBuilder = true)
public record LeadershipTransferView(
        OperationView operation, String target, String sourceLeader, String sourceTerm,
        TransferStage.Phase phase, TransferStage.SendState sendState,
        TransferStage.Result result, TransferReason reason,
        LeadershipTransferIntent.Resolution resolution, String retryAdmission,
        UUID blockingOperationId, String observedLeader, String observedTerm, String observedAt,
        String readiness, String elapsedMillis, String operationRevision, RecoveryView recovery,
        boolean attemptActive, java.util.List<String> allowedRecoveryModes) {

    static LeadershipTransferView from(LeadershipTransferIntent record, UUID blocker) {
        var identity = record.identity();
        var stage = record.stage();
        var finished = stage instanceof TransferStage.Finished value ? value : null;
        var operation = new OperationView(new OperationId(identity.operationId()),
                OperationType.LEADERSHIP_TRANSFER, new ControlResource.Group(identity.clusterId(), identity.groupId()),
                identity.principalId(), Instant.parse(identity.submittedAt()), Instant.parse(record.updatedAt()),
                stage.status(), finished == null ? null : finished.result().name(),
                stage.status() == OperationStatus.INDETERMINATE ? ControlFailure.Code.INDETERMINATE
                        : stage.status() == OperationStatus.FAILED ? ControlFailure.Code.INVALID_REQUEST : null,
                1, stage.status() == OperationStatus.SUCCEEDED ? 1 : 0,
                stage.status().terminal() && !record.released() ? 1 : 0);
        var ticket = stage.ticket();
        var confirmation = record.fence().confirmation();
        var attempt = record.recovery().latest();
        return new LeadershipTransferView(operation, identity.target().value(),
                ticket == null ? null : ticket.sourceNodeId().value(),
                ticket == null ? null : Long.toString(ticket.sourceTerm()), stage.phase(), stage.sendState(),
                finished == null ? null : finished.result(), finished == null
                ? stage instanceof TransferStage.Prepared ? TransferReason.PREPARED : TransferReason.PREPARING
                : finished.reason(), record.resolution(), blocker == null ? "ALLOWED" : "BLOCKED", blocker,
                confirmation == null ? null : confirmation.leaderId().value(),
                confirmation == null ? null : Long.toString(confirmation.term()), record.fence().confirmedAt(),
                confirmation == null ? "UNKNOWN" : "QUORUM_CONFIRMED_AT_SAMPLE",
                Long.toString(record.elapsedMillis()), Long.toString(record.revision()),
                attempt == null ? null : new RecoveryView(
                attempt.id(), attempt.mode(), attempt.state(), attempt.startedAt(),
                Long.toString(attempt.elapsedMillis()), attempt.outcome(),
                Long.toString(record.recovery().attemptCount())), false, java.util.List.of());
    }

    public record RecoveryView(UUID attemptId, TransferRecovery.Mode mode, TransferRecovery.State state,
                               String startedAt, String elapsedMillis, TransferReason outcome, String attemptCount) {}
}
