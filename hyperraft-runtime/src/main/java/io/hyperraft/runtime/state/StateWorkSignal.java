package io.hyperraft.runtime.state;

import java.util.concurrent.locks.LockSupport;

/**
 * Signals published State work to the stripe's existing managed worker.
 *
 * <p>Publishers never execute State work. A wake permit survives publication
 * immediately before the worker parks; work published before binding is seen by
 * the worker's first mailbox drain. The stripe owns binding and retirement.
 */
final class StateWorkSignal {
    private volatile Thread worker;

    /**
     * Binds the consuming worker before it examines the mailbox.
     */
    void bind() {
        worker = Thread.currentThread();
    }

    /**
     * Wakes the worker after successful publication or a stop transition.
     */
    void signal() {
        LockSupport.unpark(worker);
    }

    /**
     * Waits after an empty drain, consuming an already published wake permit.
     *
     * <p>Spurious wakeups are handled by the stripe's next mailbox drain. This
     * method does not clear the interrupted flag or perform timed polling.
     */
    void awaitWork() {
        LockSupport.park(this);
    }

    /**
     * Releases the thread reference after the worker retires accepted work.
     */
    void clear() {
        worker = null;
    }
}
