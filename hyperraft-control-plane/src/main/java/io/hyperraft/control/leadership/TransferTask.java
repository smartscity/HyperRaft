package io.hyperraft.control.leadership;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Owns the finite lifetime and send permission of one Control worker invocation.
 *
 * <p>Shutdown joins the send monitor before the metadata lock can be released.
 * Cancellation requests cleanup; it never claims that an already entered send
 * section had no effect. The network adapter bounds every wait inside it.
 */
final class TransferTask {
    private enum State { ACTIVE, CANCEL_REQUESTED, STOPPED, FINISHED }
    private final java.util.UUID operationId;
    private final TransferBudget budget;
    private final AtomicReference<State> state = new AtomicReference<>(State.ACTIVE);

    TransferTask(java.util.UUID operationId, TransferBudget budget) {
        this.operationId = java.util.Objects.requireNonNull(operationId);
        this.budget = budget;
    }

    java.util.UUID operationId() {
        return operationId;
    }

    TransferBudget budget() {
        return budget;
    }

    boolean cancelled() {
        return state.get() == State.CANCEL_REQUESTED;
    }

    void cancel() {
        state.compareAndSet(State.ACTIVE, State.CANCEL_REQUESTED);
    }

    synchronized <T> T send(boolean cleanup, Supplier<T> request) {
        check(cleanup);
        return request.get();
    }

    void check(boolean cleanup) {
        State current = state.get();
        if (current == State.STOPPED || current == State.FINISHED
                || Thread.currentThread().isInterrupted()) {
            throw new TransferControlFailure(TransferReason.CONTROL_STOPPED);
        }
        if (!cleanup && current == State.CANCEL_REQUESTED) {
            throw new TransferControlFailure(TransferReason.CANCELLED);
        }
        budget.remaining(cleanup);
    }

    synchronized void stop() {
        state.set(State.STOPPED);
    }

    synchronized void finish() {
        if (state.get() != State.STOPPED) {
            state.set(State.FINISHED);
        }
    }
}
