package io.hyperraft.control.rebalance.plan;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Owns one worker's finite permission to enter protocol sends and durable transitions.
 *
 * <p>Shutdown joins the send monitor and later the owning work registry before
 * releasing the metadata lock. Stopping a worker never declares a sent action
 * cancelled or removes its durable guard.
 */
final class RebalanceTask {
    private enum State { ACTIVE, CANCEL_REQUESTED, STOPPED }
    private final UUID operationId;
    private final UUID attemptId;
    private final RebalanceReadBudget budget;
    private final java.util.concurrent.atomic.AtomicReference<State> state =
            new java.util.concurrent.atomic.AtomicReference<>(State.ACTIVE);

    RebalanceTask(UUID operationId, UUID attemptId, RebalanceReadBudget budget) {
        this.operationId = java.util.Objects.requireNonNull(operationId);
        this.attemptId = java.util.Objects.requireNonNull(attemptId);
        this.budget = java.util.Objects.requireNonNull(budget);
    }

    UUID operationId() {
        return operationId;
    }

    UUID attemptId() {
        return attemptId;
    }

    RebalanceReadBudget budget() {
        return budget;
    }

    void check() {
        if (state.get() == State.STOPPED) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CONTROL_STOPPED);
        }
        if (state.get() == State.CANCEL_REQUESTED) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CANCELLED);
        }
        budget.remaining();
    }

    synchronized <T> T cancel(java.util.function.Supplier<T> publication) {
        T result = publication.get();
        state.compareAndSet(State.ACTIVE, State.CANCEL_REQUESTED);
        return result;
    }

    synchronized <T> T send(Supplier<T> work) {
        check();
        return work.get();
    }

    synchronized void stop() {
        state.set(State.STOPPED);
    }
}
