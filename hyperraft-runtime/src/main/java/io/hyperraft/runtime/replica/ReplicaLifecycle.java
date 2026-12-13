package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Publishes lifecycle independently of Raft role and owns one shutdown proof.
 *
 * <p>The agent serializes state transitions. The terminal state and its
 * completion are installed together before any rejection can reenter stop.
 * Only the drain of the original dispatcher and its resources may settle it.
 */
final class ReplicaLifecycle {
    private enum Status {
        NEW, RUNNING, FAILED, STOPPED
    }

    private record State(Status status, Throwable cause, CompletableFuture<Void> drain) {
    }

    private volatile State state = new State(Status.NEW, null, null);

    void start() {
        requireNew();
        state = new State(Status.RUNNING, null, null);
    }

    void requireNew() {
        if (state.status() != Status.NEW) {
            throw new IllegalStateException("a replica lifetime cannot restart; assemble a new instance");
        }
    }

    /**
     * The first caller owns teardown. Later calls observe the same outcome.
     */
    boolean beginStop(Throwable failure) {
        if (state.drain() != null) {
            return false;
        }
        state = failure == null
                ? new State(Status.STOPPED, new RuntimeFailure(RuntimeFailure.Reason.SERVER_STOPPED),
                        new CompletableFuture<>())
                : new State(Status.FAILED, failure, new CompletableFuture<>());
        return true;
    }

    Throwable stopCause() {
        return state.cause();
    }

    /**
     * Links the shared proof only after synchronous teardown is complete.
     */
    void drainAfter(CompletionStage<Void> cleanup) {
        var completion = state.drain();
        cleanup.whenComplete((ignored, failure) -> {
            if (failure == null) {
                completion.complete(null);
            } else {
                completion.completeExceptionally(failure);
            }
        });
    }

    /**
     * A waiter cannot cancel or prematurely complete the shared proof.
     */
    CompletionStage<Void> drain() {
        return state.drain().minimalCompletionStage();
    }

    boolean running() {
        return state.status() == Status.RUNNING;
    }

    String failure() {
        var current = state;
        return current.status() == Status.FAILED ? "replica operation failed: " + current.cause() : null;
    }
}
