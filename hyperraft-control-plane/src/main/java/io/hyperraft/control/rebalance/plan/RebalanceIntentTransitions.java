package io.hyperraft.control.rebalance.plan;

import java.util.Objects;

/**
 * Rejects history rewrites at the durable publication boundary.
 *
 * <p>Domain executors still own evidence collection and permission checks.
 * This policy independently protects identity, spent transfer allowances,
 * attempt ordering and the single-send state across every store update.
 */
final class RebalanceIntentTransitions {
    private RebalanceIntentTransitions() {}

    static void validate(RebalanceExecutionIntent before, RebalanceExecutionIntent after,
                         PreparedRebalancePlan plan) {
        if (!before.operationId().equals(after.operationId()) || !before.planId().equals(after.planId())
                || !before.planDigest().equals(after.planDigest())
                || !before.principalId().equals(after.principalId())
                || !before.executeKeyHash().equals(after.executeKeyHash())
                || before.createdAt() != after.createdAt() || before.revision() != after.revision()
                || after.updatedAt() < before.updatedAt() || before.released()
                || after.groupIndex() < before.groupIndex()
                || after.groupIndex() > before.groupIndex() + 1
                || after.groupIndex() > plan.scope().size()
                || !after.progress().completedGroups().equals(plan.groupOrder().subList(0, after.groupIndex()))
                || !after.progress().transferConsumedGroups().containsAll(before.progress().transferConsumedGroups())
                || after.progress().settledSteps() < before.progress().settledSteps()
                || before.progress().historicalOutcome() == RebalanceProgress.HistoricalOutcome.UNKNOWN
                && after.progress().historicalOutcome() != RebalanceProgress.HistoricalOutcome.UNKNOWN
                || after.guardedGroup() != null
                && (after.groupIndex() == plan.groupOrder().size()
                || !after.guardedGroup().equals(plan.groupOrder().get(after.groupIndex())))) {
            throw new IllegalArgumentException("S2 transition rewrites execution identity or progress");
        }
        validateAttempt(before, after);
        if (!Objects.equals(before.cancellation(), after.cancellation())) {
            var cancellation = after.cancellation();
            if (cancellation == null || !cancellation.attemptId().equals(before.attempt().attemptId())
                    || cancellation.expectedRevision() != before.revision()
                    || before.cancellation() != null
                    && before.cancellation().attemptId().equals(cancellation.attemptId())) {
                throw new IllegalArgumentException("cancellation cannot rewrite an attempt's request");
            }
        }
        if (after.groupIndex() != before.groupIndex() || after.released()) {
            if (!after.stage().safeToClose()) {
                throw new IllegalArgumentException("unsettled step cannot release a Group");
            }
        }
        if (before.stage() instanceof RebalanceStage.Admin old
                && after.stage() instanceof RebalanceStage.Admin next
                && old.step().intent().stepId().equals(next.step().intent().stepId())) {
            if (!old.step().intent().equals(next.step().intent())
                    || old.step().ticket() != null && !old.step().ticket().equals(next.step().ticket())
                    || old.step().mayHaveBeenSent() && !next.step().mayHaveBeenSent()
                    || old.step() instanceof RebalanceStep.Settled
                    && !(next.step() instanceof RebalanceStep.Settled)
                    || old.step() instanceof RebalanceStep.Settled settled
                    && settled.evidence().owner().outcome() != null
                    && next.step() instanceof RebalanceStep.Settled replacement
                    && !settled.evidence().owner().outcome().equals(replacement.evidence().owner().outcome())
                    || old.step() instanceof RebalanceStep.Preparing && next.step() instanceof RebalanceStep.Sent) {
                throw new IllegalArgumentException("S2 transition rewrites a step send");
            }
        } else if (!Objects.equals(before.stage(), after.stage()) && !before.stage().safeToClose()) {
            boolean childResolved = before.stage() instanceof RebalanceStage.Transfer old
                    && after.stage() instanceof RebalanceStage.Transfer next
                    && old.childId().equals(next.childId()) && old.target().equals(next.target())
                    && (old.proof() == null || next.proof() != null);
            if (!childResolved) {
                throw new IllegalArgumentException("unsettled action cannot be discarded");
            }
        }
    }

    private static void validateAttempt(RebalanceExecutionIntent before, RebalanceExecutionIntent after) {
        var old = before.attempt();
        var next = after.attempt();
        if (old.attemptId().equals(next.attemptId())) {
            if (old.number() != next.number() || old.mode() != next.mode()
                    || !old.keyHash().equals(next.keyHash()) || !old.principalId().equals(next.principalId())
                    || old.expectedRevision() != next.expectedRevision()
                    || old.startedAt() != next.startedAt() || old.stopsAt() != next.stopsAt()
                    || next.elapsedMillis() < old.elapsedMillis() || old.finished() && !next.finished()
                    || !before.previousAttempts().equals(after.previousAttempts())) {
                throw new IllegalArgumentException("attempt budget or identity was renewed");
            }
        } else {
            if (!old.finished() || next.number() != old.number() + 1 || next.finished()
                    || next.expectedRevision() != before.revision()
                    || after.previousAttempts().isEmpty()
                    || !after.previousAttempts().getLast().equals(old)) {
                throw new IllegalArgumentException("invalid explicit recovery attempt");
            }
            var expected = RebalanceAttemptHistory.next(before, next.mode(), next.startedAt());
            if (!expected.equals(after.previousAttempts())) {
                throw new IllegalArgumentException("recovery history rewritten");
            }
        }
    }
}
