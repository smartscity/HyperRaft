package io.hyperraft.runtime.replica;

import java.util.concurrent.locks.LockSupport;

/**
 * Wakes the existing protocol owner when admitted work or storage completion is ready.
 *
 * <p>The signal owns no worker and executes no protocol work. A permit survives
 * publication before the owner's next park; shutdown releases the thread reference.
 */
final class ReplicaReadySignal {
    private volatile Thread owner;

    /**
     * Binds the actual protocol owner at the beginning of its current turn.
     */
    void observeOwner() {
        owner = Thread.currentThread();
    }

    /**
     * Signals available work from any thread without invoking an owner continuation.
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
