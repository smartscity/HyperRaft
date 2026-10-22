package io.hyperraft.control.rebalance.plan;

import java.util.ArrayList;
import java.util.List;

/**
 * Retains bounded idempotency receipts independently of disposable diagnostics.
 *
 * <p>Only finished attempts older than the documented retention may expire.
 * One additional slot is reserved for a safely proved CLOSE so ordinary
 * receipt pressure cannot consume the final local release admission.
 */
final class RebalanceAttemptHistory {
    static final int LIMIT = 1024;
    private static final long RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1000;

    private RebalanceAttemptHistory() {}

    static List<RebalanceAttempt> next(RebalanceExecutionIntent operation, RebalanceAttempt.Mode mode, long now) {
        var retained = new ArrayList<>(operation.previousAttempts().stream()
                .filter(attempt -> now - attempt.startedAt() - attempt.elapsedMillis() < RETENTION_MILLIS)
                .toList());
        retained.add(operation.attempt());
        boolean closing = mode == RebalanceAttempt.Mode.CLOSE && operation.stage().safeToClose();
        if (retained.size() > LIMIT + (closing ? 1 : 0)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL);
        }
        return List.copyOf(retained);
    }
}
