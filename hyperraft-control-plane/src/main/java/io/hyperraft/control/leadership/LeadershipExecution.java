package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import java.util.UUID;

/**
 * Sends Start once, then observes or closes that exact attempt within its original budget.
 *
 * <p>SEND_INTENT is already forced by admission. Neither errors nor a new Leader
 * create another Start. Retiring is one finite cleanup pass, never an election.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipExecution {
    private final LeadershipAdministration administration;
    private final LeadershipTransferLedger ledger;
    private final LeadershipObserver observer;
    private final LeadershipEvidence evidence;
    private final LeadershipWork work;
    private final LeadershipObservation observation;

    void run(TransferTask task) {
        UUID id = task.operationId();
        TransferTicket ticket = ledger.get(id).stage().ticket();
        TransferReason reason = TransferReason.UNKNOWN_OUTCOME;
        try {
            var target = observer.target(ticket.targetNodeId(), ticket.groupId(), task, false);
            if (!target.incarnation().equals(ticket.targetIncarnation().value())
                    || target.membership().configurationLogIndex() != ticket.configurationLogIndex()
                    || !target.membership().configurationDigest().equals(ticket.configurationDigest())) {
                throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
            }
            observer.requireCapabilities(ticket.sourceNodeId(), ticket.groupId(), task, false);
            // Exactly one semantic Start. A failed reply never returns to this line.
            try {
                task.send(false, () -> administration.request(ticket.sourceNodeId(), ticket.groupId(),
                        new AdminTransferCommand.Start(ticket, task.budget().remaining(false)),
                        task.budget().rpcTimeout(false)));
            } finally {
                ledger.update(id, before -> before.toBuilder().stage(
                        ((TransferStage.Executing) before.stage()).observed(TransferStage.Phase.OBSERVING)).build());
            }
            observation.observe(ticket, task, false);
            reason = outcomeReason(ledger.get(id));
        } catch (TransferControlFailure failure) {
            reason = failure.reason();
            if (reason == TransferReason.DEADLINE_EXCEEDED || reason == TransferReason.OBSERVATION_LIMIT
                    || reason == TransferReason.UNKNOWN_OUTCOME || reason == TransferReason.CONTROL_STOPPED) {
                TransferReason recorded = reason;
                ledger.update(id, before -> before.finish(TransferStage.Result.UNKNOWN_OUTCOME, recorded));
            }
        }
        // On shutdown no cleanup request may escape the stopped send monitor.
        if (reason != TransferReason.CONTROL_STOPPED && !observation.safe(id)) {
            try {
                evidence.retire(ticket, UUID.randomUUID(), task);
                evidence.inspect(ticket, task);
                if (!observation.safe(id)) {
                    observation.observe(ticket, task, true);
                }
            } catch (TransferControlFailure unavailable) {
                reason = unavailable.reason();
            }
        }
        if (reason != TransferReason.CONTROL_STOPPED) {
            try {
                evidence.install(ticket, task);
            } catch (TransferControlFailure stopped) {
                reason = stopped.reason();
            }
        }
        var current = ledger.get(id);
        var result = targetConfirmed(current) ? TransferStage.Result.TARGET_CONFIRMED
                : noTrigger(current) ? task.cancelled() ? TransferStage.Result.CANCELLED_BEFORE_TRIGGER
                : TransferStage.Result.REJECTED : TransferStage.Result.UNKNOWN_OUTCOME;
        TransferReason finalReason = result == TransferStage.Result.TARGET_CONFIRMED
                ? TransferReason.TARGET_CONFIRMED : reason;
        work.publishIdle(id, task, () -> new LeadershipCompletion(ledger).finish(id, task, result, finalReason));
    }

    void closePrepared(TransferTask task) {
        UUID id = task.operationId();
        var ticket = ledger.get(id).stage().ticket();
        try {
            if (ticket != null) {
                evidence.retire(ticket, UUID.randomUUID(), task);
                evidence.install(ticket, task);
            }
        } catch (TransferControlFailure unavailable) {
            // The durable record has never allowed Start. A failed best-effort
            // slot closure does not create an election; the remote preparation expires.
        }
        work.publishIdle(id, task, () -> new LeadershipCompletion(ledger).finish(id, task,
                TransferStage.Result.CANCELLED_BEFORE_TRIGGER, TransferReason.CANCELLED));
    }

    static boolean targetConfirmed(LeadershipTransferIntent record) {
        var confirmation = record.fence().confirmation();
        return record.stage().ticket() != null && confirmation != null
                && confirmation.fences(record.stage().ticket())
                && confirmation.leaderId().equals(record.identity().target());
    }

    private static boolean noTrigger(LeadershipTransferIntent record) {
        return record.fence().source() != null
                && record.fence().source().kind() == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER;
    }

    private static TransferReason outcomeReason(LeadershipTransferIntent record) {
        return targetConfirmed(record) ? TransferReason.TARGET_CONFIRMED
                : record.fence().confirmation() != null ? TransferReason.TERM_FENCED
                : TransferReason.NEEDS_RECOVERY;
    }
}
