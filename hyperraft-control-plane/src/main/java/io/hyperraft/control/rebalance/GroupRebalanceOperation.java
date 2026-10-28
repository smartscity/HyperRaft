package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one admitted Group target, completion, and diagnostic phase.
 *
 * <p>No stored phase or action authorizes a Raft transition. The worker uses
 * only a fresh {@link RebalanceObservation} to choose its next action.
 * Terminal transitions serialize worker and shutdown outcomes and publish the
 * status before notifying the future. Inline callbacks run outside this monitor.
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

    /**
     * Reports an owner-published terminal result, excluding caller cancellation.
     */
    boolean finished() {
        return result.isDone() && terminalStatus();
    }

    synchronized void observed(RebalanceObservation actual, RebalanceAction action) {
        if (acceptsTransition()) {
            RebalanceStatus.Phase phase = action instanceof RebalanceAction.Wait
                    ? RebalanceStatus.Phase.WAITING : RebalanceStatus.Phase.ACTING;
            status = new RebalanceStatus(target, phase, actual, action, null);
        }
    }

    synchronized void retry(RebalanceFailure.Reason reason) {
        if (acceptsTransition()) {
            RebalanceStatus old = status;
            status = new RebalanceStatus(target, RebalanceStatus.Phase.OBSERVING,
                    old.actual(), old.action(), reason);
        }
    }

    void complete(RebalanceObservation actual) {
        if (terminate(RebalanceStatus.Phase.COMPLETED, actual, null)) {
            result.complete(actual);
        }
    }

    void fail(RebalanceFailure failure) {
        if (terminate(RebalanceStatus.Phase.BLOCKED, null, failure.reason())) {
            result.completeExceptionally(failure);
        }
    }

    void failUnexpected(Throwable failure) {
        if (terminate(RebalanceStatus.Phase.FAILED, null, RebalanceFailure.Reason.INTERNAL_FAILURE)) {
            result.completeExceptionally(failure);
        }
    }

    /**
     * Elects one terminal outcome without running caller callbacks under the lock.
     */
    private synchronized boolean terminate(RebalanceStatus.Phase phase,
                                          RebalanceObservation actual,
                                          RebalanceFailure.Reason reason) {
        if (!acceptsTransition()) {
            return false;
        }
        boolean completed = phase == RebalanceStatus.Phase.COMPLETED;
        status = new RebalanceStatus(target, phase, completed ? actual : status.actual(),
                completed ? new RebalanceAction.Complete() : status.action(), reason);
        return true;
    }

    /**
     * Checks transition admission while the operation monitor is held.
     */
    private boolean acceptsTransition() {
        return !result.isDone() && !terminalStatus();
    }

    /**
     * Recognizes the immutable terminal phases published by this owner.
     */
    private boolean terminalStatus() {
        return switch (status.phase()) {
            case COMPLETED, BLOCKED, FAILED -> true;
            default -> false;
        };
    }
}
