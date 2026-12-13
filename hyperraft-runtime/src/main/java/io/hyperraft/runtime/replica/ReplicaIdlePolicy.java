package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Selects a shared worker's bounded pause after a pass with no progress.
 *
 * <p>Only a roster entirely blocked on follower storage can rely on
 * completion signals. Every other pass retains the ordinary cadence for
 * protocol deadlines, reads, append batching and control work.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicaIdlePolicy {
    private static final long POLL_NANOS = 200_000;
    private static final long FOLLOWER_IO_NANOS = 1_000_000;

    private final Supplier<List<ReplicaRuntime>> roster;
    private final boolean awaitFollowers;
    private final LongConsumer park;
    private volatile Thread waiter;

    /**
     * Samples the scheduling option once at dispatcher construction.
     */
    static ReplicaIdlePolicy configured(Supplier<List<ReplicaRuntime>> roster) {
        return new ReplicaIdlePolicy(roster, Boolean.getBoolean("hyperraft.experimental.replicaIdle"),
                LockSupport::parkNanos);
    }

    /**
     * Registers before checking roster identity. An earlier roster change
     * prevents the longer park. A later one leaves an unpark permit.
     */
    void pause(List<ReplicaRuntime> pass) {
        if (!awaitFollowers || !allWaiting(pass)) {
            park.accept(POLL_NANOS);
            return;
        }
        waiter = Thread.currentThread();
        try {
            if (roster.get() == pass) {
                park.accept(FOLLOWER_IO_NANOS);
            }
        } finally {
            waiter = null;
        }
    }

    /**
     * A single runnable or independently timed Group vetoes the longer pause.
     */
    private static boolean allWaiting(List<ReplicaRuntime> pass) {
        for (int i = 0; i < pass.size(); i++) {
            if (!pass.get(i).awaitingFollowerStorage()) {
                return false;
            }
        }
        return !pass.isEmpty();
    }

    /**
     * Called after publishing a new immutable roster. No protocol code runs here.
     */
    void rosterChanged() {
        LockSupport.unpark(waiter);
    }
}
