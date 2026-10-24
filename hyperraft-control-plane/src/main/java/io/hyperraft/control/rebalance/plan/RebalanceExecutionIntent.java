package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.Builder;

/**
 * Owns one plan's durable execution identity, current Group guard and legal progress.
 *
 * <p>Worker completion does not release the guard. Release requires the current
 * action to be closed and settled, and a terminal disposition explicitly
 * published with it. A restarted attempt must be marked interrupted before
 * any new work; startup itself does not send protocol requests.
 */
@Builder(toBuilder = true)
public record RebalanceExecutionIntent(UUID operationId, UUID planId, String planDigest,
                                       String principalId, String executeKeyHash,
                                       long revision, long createdAt, long updatedAt,
                                       Status status, String reason, int groupIndex,
                                       String guardedGroup, RebalanceStage stage,
                                       RebalanceProgress progress, RebalanceAttempt attempt,
                                       List<RebalanceAttempt> previousAttempts, RebalanceCancellation cancellation,
                                       RebalanceConflict conflict) {
    public enum Status { RUNNING, PAUSED, INDETERMINATE, REPLAN_REQUIRED, COMPLETED, CLOSED }

    public RebalanceExecutionIntent {
        Objects.requireNonNull(operationId);
        Objects.requireNonNull(planId);
        CanonicalGovernanceEncoding.requireDigest(planDigest);
        CanonicalGovernanceEncoding.requireDigest(executeKeyHash);
        CanonicalGovernanceEncoding.identity(principalId);
        CanonicalGovernanceEncoding.identity(reason);
        Objects.requireNonNull(status);
        Objects.requireNonNull(stage);
        Objects.requireNonNull(progress);
        Objects.requireNonNull(attempt);
        previousAttempts = List.copyOf(previousAttempts);
        if (guardedGroup != null) {
            CanonicalGovernanceEncoding.identity(guardedGroup);
        }
        if (revision < 1 || createdAt < 0 || updatedAt < createdAt
                || groupIndex < 0 || groupIndex > 128 || previousAttempts.size() > RebalanceAttemptHistory.LIMIT + 1
                || previousAttempts.stream().anyMatch(value -> !value.finished())
                || groupIndex != progress.completedGroups().size()
                || guardedGroup == null && (!stage.safeToClose() || !attempt.finished()
                || status != Status.COMPLETED && status != Status.CLOSED && status != Status.REPLAN_REQUIRED)
                || (status == Status.COMPLETED || status == Status.CLOSED) && guardedGroup != null) {
            throw new IllegalArgumentException("invalid Rebalance lifecycle or release evidence");
        }
        if (stage instanceof RebalanceStage.Admin admin
                && (!admin.step().intent().operationId().equals(operationId)
                || guardedGroup != null && !admin.step().intent().groupId().value().equals(guardedGroup))) {
            throw new IllegalArgumentException("step is outside the held Group");
        }
        if (stage instanceof RebalanceStage.Transfer transfer
                && guardedGroup != null && !progress.transferConsumedGroups().contains(guardedGroup)) {
            throw new IllegalArgumentException("S1 child has no consumed parent allowance");
        }
    }

    public boolean released() {
        return guardedGroup == null;
    }

    /**
     * Exhausts only the interrupted attempt while retaining possible effects and exclusion.
     */
    public RebalanceExecutionIntent interrupted(long now) {
        if (attempt.finished()) {
            return this;
        }
        return toBuilder().status(Status.INDETERMINATE).reason("CONTROL_RESTARTED")
                .updatedAt(Math.max(now, updatedAt()))
                .attempt(attempt.finish(attempt.stopsAt() - attempt.startedAt())).build();
    }
}
