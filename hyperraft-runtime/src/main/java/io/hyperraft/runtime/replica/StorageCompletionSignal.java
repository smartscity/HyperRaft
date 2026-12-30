package io.hyperraft.runtime.replica;

import java.util.concurrent.locks.LockSupport;

/**
 * Wakes the existing protocol owner when asynchronous storage completes.
 *
 * <p>The signal owns no worker and executes no protocol work. A permit survives
 * completion before the owner's next park; shutdown releases the thread reference.
 */
final class StorageCompletionSignal {
    private volatile Thread owner;
    private volatile CompletionBatch batch;

    /**
     * Binds the thread that admits the current storage operation.
     */
    void observeOwner() {
        observeOwner(null);
    }

    /**
     * Only a routed publication can share its dispatcher's notification.
     * Standalone replicas and unrelated storage barriers wake directly.
     */
    void observeOwner(CompletionBatch batch) {
        this.batch = batch;
        owner = Thread.currentThread();
    }

    /**
     * Only the submitting worker can rely on this completion waking it.
     */
    boolean targetsCurrentThread() {
        return owner == Thread.currentThread();
    }

    /**
     * Only the exact event set captured at submission may replace polling.
     * A roster change cannot redirect an in-flight notification.
     */
    boolean targets(CompletionBatch events) {
        return batch == events && events != null && targetsCurrentThread();
    }

    /**
     * Signals completion from any thread without invoking an owner continuation.
     */
    void signal() {
        CompletionBatch current = batch;
        if (current == null) {
            LockSupport.unpark(owner);
        } else {
            current.signal();
        }
    }

    /**
     * Releases the owner on stop; subsequent signals become harmless.
     */
    void clear() {
        owner = null;
        batch = null;
    }
}
