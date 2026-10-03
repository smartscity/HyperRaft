package io.hyperraft.client.request;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Common completion invariant; subclasses own their distinct retry and outcome
 * semantics.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
abstract class ClientExchange<R> {
    private final long requestId;
    private final long deadline;
    private final Runnable release;
    private final AtomicBoolean done = new AtomicBoolean();
    private final CompletableFuture<R> result = new CompletableFuture<>();

    abstract void start();

    abstract void timedOut();

    abstract void transportFailed();

    final void expire(long now) {
        if (now >= deadline) {
            timedOut();
        }
    }

    final long requestId() {
        return requestId;
    }

    final long deadline() {
        return deadline;
    }

    final boolean done() {
        return done.get();
    }

    final CompletableFuture<R> result() {
        return result;
    }

    final void succeed(R value) {
        if (finish()) {
            result.complete(value);
        }
    }

    final void fail(Throwable failure) {
        if (finish()) {
            result.completeExceptionally(failure);
        }
    }

    final void cancel() {
        finish();
    }

    private boolean finish() {
        if (!done.compareAndSet(false, true)) {
            return false;
        }
        release.run();
        return true;
    }
}
