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

    /**
     * Binds the thread that admits the current storage operation.
     */
    void observeOwner() {
        owner = Thread.currentThread();
    }

    /**
     * Only the submitting worker can rely on this completion waking it.
     */
    boolean targetsCurrentThread() {
        return owner == Thread.currentThread();
    }

    /**
     * Signals completion from any thread without invoking an owner continuation.
     */
    void signal() {
        LockSupport.unpark(owner);
    }

    /**
     * Releases the owner on stop; subsequent signals become harmless.
     */
    void clear() {
        owner = null;
    }
}
