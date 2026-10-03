package io.hyperraft.runtime.state;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;

/** Command carrying a business read and its deadline to the Group's serial stripe. */
final class StateQuery<R> implements StateWork {
    private final ApplyGroup group;
    private final StateStripe stripe;
    private final Callable<R> callback;
    private final long deadlineNanos;
    private final CompletableFuture<R> result = new CompletableFuture<>();
    private boolean queued;

    StateQuery(ApplyGroup group, StateStripe stripe, Callable<R> callback, long deadlineNanos) {
        this.group = group;
        this.stripe = stripe;
        this.callback = callback;
        this.deadlineNanos = deadlineNanos;
    }

    void queued() {
        queued = true;
    }

    boolean ready() {
        try {
            group.requireQueryable();
            return true;
        } catch (RuntimeFailure failure) {
            result.completeExceptionally(failure);
            return false;
        }
    }

    @Override
    public void execute() {
        releaseCredit();
        if (result.isDone()) {
            return;
        }
        try {
            if (!stripe.running()) {
                throw new RuntimeFailure(Reason.SERVER_STOPPED);
            }
            R value = group.query(callback, deadlineNanos);
            result.complete(value);
        } catch (Exception failure) {
            result.completeExceptionally(failure);
        } catch (Error failure) {
            result.completeExceptionally(failure);
            throw failure;
        }
    }

    @Override
    public void discard() {
        releaseCredit();
        result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
    }

    void reject() {
        result.completeExceptionally(new RejectedExecutionException("BACKPRESSURE"));
    }

    CompletableFuture<R> result() {
        return result;
    }

    private void releaseCredit() {
        if (queued) {
            queued = false;
            stripe.releaseQueryCredit();
        }
    }
}
