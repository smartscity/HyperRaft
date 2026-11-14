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
    private final java.util.concurrent.atomic.AtomicReference<Runnable> scheduled =
            new java.util.concurrent.atomic.AtomicReference<>();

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
        Runnable ready = scheduled.get();
        if (ready != null) {
            ready.run();
        } else {
            LockSupport.unpark(owner);
        }
    }

    /**
     * Releases the owner on stop; subsequent signals become harmless.
     */
    void clear() {
        scheduled.set(null);
        owner = null;
    }

    /**
     * Binds one reusable scheduling identity without taking the protocol owner lock.
     */
    void bind(Runnable ready) {
        if (!scheduled.compareAndSet(null, java.util.Objects.requireNonNull(ready))) {
            throw new IllegalStateException("Replica already has a scheduling owner");
        }
    }

    /**
     * Detaches only the matching generation; a late detach cannot erase a new owner.
     */
    void unbind(Runnable ready) {
        scheduled.compareAndSet(ready, null);
        owner = null;
    }
}
