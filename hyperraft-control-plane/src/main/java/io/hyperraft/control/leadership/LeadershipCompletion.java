package io.hyperraft.control.leadership;

import java.util.UUID;

/**
 * Publishes immutable attempt outcomes and independently justified admission release.
 *
 * <p>The caller must finish the task's send permission before invoking this owner.
 * The ledger forces the resulting image before releasing the shared reservation.
 */
@lombok.RequiredArgsConstructor(access = lombok.AccessLevel.PACKAGE)
final class LeadershipCompletion {
    private final LeadershipTransferLedger ledger;

    void finish(UUID id, TransferTask task, TransferStage.Result result, TransferReason reason) {
        ledger.update(id, before -> resolved(before.finish(result, reason)
                .toBuilder().elapsedMillis(task.budget().elapsedMillis()).build()));
    }

    void recover(UUID id, TransferTask task, TransferReason reason) {
        ledger.update(id, before -> {
            var recovery = before.recovery();
            var attempt = recovery.latest();
            return resolved(before.toBuilder().recovery(new TransferRecovery(recovery.election(),
                    new TransferRecovery.Attempt(attempt.id(), attempt.keyHash(), attempt.mode(),
                            TransferRecovery.State.FINISHED, attempt.startedAt(),
                            task.budget().elapsedMillis(), reason), recovery.attemptCount())).build());
        });
    }

    static LeadershipTransferIntent resolved(LeadershipTransferIntent record) {
        if (!record.stage().status().terminal() || record.recovery().active()
                || !record.recovery().fenced(record.fence().confirmation())) {
            return record;
        }
        var ticket = record.stage().ticket();
        if (record.stage().sendState() != TransferStage.SendState.NOT_SENT
                && record.fence().proof(ticket) == null) {
            return record;
        }
        var confirmation = record.fence().confirmation();
        var resolution = confirmation != null && (ticket == null || confirmation.fences(ticket))
                ? confirmation.leaderId().equals(record.identity().target())
                ? LeadershipTransferIntent.Resolution.GOAL_OBSERVED
                : LeadershipTransferIntent.Resolution.TERM_FENCED
                : LeadershipTransferIntent.Resolution.RETIRED;
        return record.toBuilder().resolution(resolution).build();
    }
}
