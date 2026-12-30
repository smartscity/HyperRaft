package io.hyperraft.runtime.replica;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * A single accepted disk command and its drain boundary.
 *
 * <p>The worker publishes the outcome before signalling the dispatch owner.
 * No success or failure continuation runs here. Snapshot shutdown can retain
 * the outcome even if the dispatcher detaches the original operation.
 */
record StorageExecution(Runnable command, CompletableFuture<Void> outcome,
                        StorageCompletionSignal signal) implements Runnable {
    /**
     * Retains the same exceptional completion semantics as an asynchronous
     * future, including a cancellation thrown by the storage adapter.
     */
    @Override
    public void run() {
        run(() -> {});
    }

    /**
     * The shared writer releases its slot after I/O and before publishing
     * either outcome. The dispatcher alone consumes the continuation.
     */
    void run(Runnable release) {
        try {
            try {
                command.run();
            } finally {
                release.run();
            }
            outcome.complete(null);
        } catch (Throwable failure) {
            outcome.completeExceptionally(failure instanceof CompletionException
                    ? failure : new CompletionException(failure));
        } finally {
            signal.signal();
        }
    }
}
