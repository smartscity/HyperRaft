package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * Coalesces storage and ingress notifications across one dispatcher pass.
 *
 * <p>Each future remains the authoritative result for its own group. The
 * dispatcher clears the hint before scanning every owner. An earlier result
 * is visible in that scan. A later result cancels the pause or wakes the
 * registered worker. No producer runs a protocol continuation.
 */
final class CompletionBatch {
    private final AtomicBoolean ready = new AtomicBoolean();
    private volatile Thread waiter;

    /**
     * Starts a complete roster scan, including any changes since the last pass.
     */
    void beginPass() {
        ready.set(false);
    }

    /**
     * Announces the first event since the scan began. Other groups
     * retain independent outcomes and need no additional park permit.
     */
    boolean signal() {
        if (!ready.compareAndSet(false, true)) {
            return false;
        }
        Thread waiter = this.waiter;
        if (waiter != null) {
            LockSupport.unpark(waiter);
        }
        return true;
    }

    /**
     * Checked again after arming each queue. Monitor acquisition during the
     * scan can consume a park permit, so retain the readiness bit as well.
     */
    boolean ready() {
        return ready.get();
    }

    /**
     * Rechecks the hint after publishing the waiter. The normal bounded
     * idle policy still gives runnable groups and their timers precedence.
     */
    void finishPass(ReplicaIdlePolicy idle, List<ReplicaRuntime> pass, ReplicaTurn progress) {
        waiter = Thread.currentThread();
        try {
            if (!ready.get()) {
                if (progress == ReplicaTurn.ACTIVE) {
                    idle.afterProgress(pass);
                } else {
                    idle.pause(pass, this, progress == ReplicaTurn.IDLE);
                }
            }
        } finally {
            waiter = null;
        }
    }
}
