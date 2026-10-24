package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.TransferTicket;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;

/**
 * Observes fresh quorum evidence within a caller-owned bounded attempt.
 *
 * <p>This owner never starts an election. Execution and explicit recovery share
 * its safety predicate and read-only observation loop without calling each other's
 * mutation flows. Durable evidence is published by {@link LeadershipEvidence}.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipObservation {
    private final LeadershipTransferLedger ledger;
    private final LeadershipObserver observer;
    private final LeadershipEvidence evidence;

    void observe(TransferTicket ticket, TransferTask task, boolean cleanup) {
        do {
            task.check(cleanup);
            try {
                var leader = observer.leader(ticket.groupId(),
                        List.of(ticket.targetNodeId(), ticket.sourceNodeId()), task, cleanup);
                evidence.confirmation(ticket.operationId(), leader.evidence());
                if (safe(ticket.operationId())) {
                    return;
                }
            } catch (TransferControlFailure unavailable) {
                if (unavailable.reason() == TransferReason.CONTROL_STOPPED
                        || unavailable.reason() == TransferReason.CANCELLED
                        || unavailable.reason() == TransferReason.DEADLINE_EXCEEDED
                        || unavailable.reason() == TransferReason.OBSERVATION_LIMIT) {
                    throw unavailable;
                }
            }
            LockSupport.parkNanos(java.time.Duration.ofMillis(250).toNanos());
        } while (cleanup ? task.budget().live() : task.budget().advancing());
        throw new TransferControlFailure(TransferReason.DEADLINE_EXCEEDED);
    }

    boolean safe(UUID id) {
        var record = ledger.get(id);
        return (record.stage().sendState() == TransferStage.SendState.NOT_SENT
                || record.fence().proof(record.stage().ticket()) != null)
                && record.recovery().fenced(record.fence().confirmation());
    }

}
