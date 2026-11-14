package io.hyperraft.transport.aeron.peer;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * Retains a wake permit for the compatible caller-supplied peer polling worker.
 *
 * <p>A publication before binding or before park survives; this object owns no
 * worker, executor or protocol continuation. The worker clears its binding on exit.
 */
final class AeronPeerWakeup {
    private final AtomicBoolean signaled = new AtomicBoolean();
    private volatile Thread worker;

    void bind() {
        worker = Thread.currentThread();
    }

    void signal() {
        signaled.set(true);
        LockSupport.unpark(worker);
    }

    void await(long nanos) {
        if (nanos > 0 && !signaled.getAndSet(false)) {
            LockSupport.parkNanos(this, nanos);
        }
    }

    void clear() {
        worker = null;
    }
}
