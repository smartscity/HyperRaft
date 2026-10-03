package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one admitted Group target, completion, and diagnostic phase.
 *
 * <p>No stored phase or action authorizes a Raft transition. The worker uses
 * only a fresh {@link RebalanceObservation} to choose its next action.
 */
final class GroupRebalanceOperation {
    private final GroupPlacementTarget target;
    private final CompletableFuture<RebalanceObservation> result = new CompletableFuture<>();
    private volatile RebalanceStatus status;

    GroupRebalanceOperation(GroupPlacementTarget target) {
        this.target = target;
        status = new RebalanceStatus(target, RebalanceStatus.Phase.OBSERVING,
                null, null, null);
    }

    GroupPlacementTarget target() {
        return target;
    }

    CompletableFuture<RebalanceObservation> result() {
        return result;
    }

    RebalanceStatus status() {
        return status;
    }

    void observed(RebalanceObservation actual, RebalanceAction action) {
        if (!result.isDone()) {
            RebalanceStatus.Phase phase = action instanceof RebalanceAction.Wait
                    ? RebalanceStatus.Phase.WAITING : RebalanceStatus.Phase.ACTING;
            status = new RebalanceStatus(target, phase, actual, action, null);
        }
    }

    void retry(RebalanceFailure.Reason reason) {
        if (!result.isDone()) {
            RebalanceStatus old = status;
            status = new RebalanceStatus(target, RebalanceStatus.Phase.OBSERVING,
                    old.actual(), old.action(), reason);
        }
    }

    void complete(RebalanceObservation actual) {
        if (result.complete(actual)) {
            status = new RebalanceStatus(target, RebalanceStatus.Phase.COMPLETED,
                    actual, new RebalanceAction.Complete(), null);
        }
    }

    void fail(RebalanceFailure failure) {
        if (result.completeExceptionally(failure)) {
            RebalanceStatus old = status;
            status = new RebalanceStatus(target, RebalanceStatus.Phase.BLOCKED,
                    old.actual(), old.action(), failure.reason());
        }
    }

    void failUnexpected(Throwable failure) {
        if (result.completeExceptionally(failure)) {
            RebalanceStatus old = status;
            status = new RebalanceStatus(target, RebalanceStatus.Phase.FAILED,
                    old.actual(), old.action(), RebalanceFailure.Reason.INTERNAL_FAILURE);
        }
    }
}
