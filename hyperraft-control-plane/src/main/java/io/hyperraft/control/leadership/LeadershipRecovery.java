package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.util.List;
import java.util.UUID;

/**
 * Runs one explicitly requested recovery attempt without replaying the original target.
 *
 * <p>CHECK only reads. RETIRE only closes known tickets. Only REVALIDATE_TERM
 * may prepare and consume a new, separately recorded normal-election ticket.
 * An unresolved recovery ticket cannot be replaced by another election.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipRecovery {
    private final LeadershipAdministration administration;
    private final LeadershipTransferLedger ledger;
    private final LeadershipObserver observer;
    private final LeadershipActivation activation;
    private final LeadershipEvidence evidence;
    private final LeadershipObservation observation;
    private final LeadershipWork work;

    void run(TransferTask task) {
        UUID id = task.operationId();
        var mode = ledger.get(id).recovery().latest().mode();
        TransferReason reason = TransferReason.NEEDS_RECOVERY;
        try {
            for (var ticket : evidence.tickets(id)) {
                if (mode == TransferRecovery.Mode.RETIRE) {
                    evidence.retire(ticket, ledger.get(id).recovery().latest().id(), task);
                }
                evidence.inspect(ticket, task);
            }
            if (!observation.safe(id)) {
                var original = ledger.get(id).stage().ticket();
                var leader = observer.leader(original.groupId(),
                        List.of(original.sourceNodeId(), original.targetNodeId()), task, true);
                evidence.confirmation(id, leader.evidence());
                if (!observation.safe(id) && mode == TransferRecovery.Mode.REVALIDATE_TERM) {
                    revalidate(original, leader, task);
                }
            }
            if (mode != TransferRecovery.Mode.CHECK) {
                for (var ticket : evidence.tickets(id)) {
                    evidence.install(ticket, task);
                }
            }
            reason = observation.safe(id) ? TransferReason.RETIRED : TransferReason.NEEDS_RECOVERY;
        } catch (TransferControlFailure failure) {
            reason = failure.reason();
        }
        TransferReason outcome = reason;
        work.publishIdle(id, task, () -> new LeadershipCompletion(ledger).recover(id, task, outcome));
    }

    private void revalidate(TransferTicket original, LeadershipObserver.ConfirmedLeader leader,
                            TransferTask task) {
        UUID id = original.operationId();
        activation.requireKnownVoters(leader);
        if (!leader.node().equals(original.sourceNodeId())
                || !leader.evidence().incarnation().equals(original.sourceIncarnation())
                || leader.evidence().term() != original.sourceTerm()) {
            throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
        }
        var record = ledger.get(id);
        var oldElection = record.recovery().election();
        if (oldElection != null && (oldElection.fence().source() == null
                || oldElection.fence().source().kind() != TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER)) {
            throw new TransferControlFailure(TransferReason.RECOVERY_TICKET_UNRESOLVED);
        }
        UUID recoveryId = record.recovery().latest().id();
        evidence.retire(original, recoveryId, task);
        if (observation.safe(id)) {
            return;
        }
        if (evidence.fence(original).source() == null
                || evidence.fence(original).source().kind()
                != TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE) {
            throw new TransferControlFailure(TransferReason.SOURCE_NOT_RETIRED);
        }
        var prepared = (AdminTransferPayload.Prepared) task.send(false, () -> administration.request(
                original.sourceNodeId(), original.groupId(), new AdminTransferCommand.PrepareRevalidation(
                        original, recoveryId, task.budget().remaining(false)), task.budget().rpcTimeout(false)));
        ledger.update(id, before -> before.toBuilder().recovery(new TransferRecovery(
                new TransferRecovery.Election(prepared.ticket(), TransferStage.SendState.NOT_SENT,
                        TransferFence.empty()), before.recovery().latest(),
                before.recovery().attemptCount())).build());
        task.check(false);
        ledger.update(id, before -> before.toBuilder().recovery(new TransferRecovery(
                before.recovery().election().sendIntent(), before.recovery().latest(),
                before.recovery().attemptCount())).build());
        try {
            task.send(false, () -> administration.request(prepared.ticket().sourceNodeId(),
                    original.groupId(), new AdminTransferCommand.Revalidate(
                            prepared.ticket(), task.budget().remaining(false)), task.budget().rpcTimeout(false)));
        } finally {
            ledger.update(id, before -> {
                var recovery = before.recovery();
                return before.toBuilder().recovery(new TransferRecovery(
                        new TransferRecovery.Election(prepared.ticket(),
                                TransferStage.SendState.SENT_OR_UNKNOWN, recovery.election().fence()),
                        recovery.latest(), recovery.attemptCount())).build();
            });
        }
        observation.observe(original, task, true);
    }
}
