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
 * <p>After a progress pass only a roster blocked on follower storage can
 * wait. A quiet coordinated pass can arm either follower ingress or
 * an active leader publication with no pending timer or runnable work.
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
        return new ReplicaIdlePolicy(roster,
                Boolean.getBoolean("hyperraft.experimental.replicaIdle") || WriteTuning.coordinated(),
                LockSupport::parkNanos);
    }

    /**
     * Registers before checking roster identity. An earlier roster change
     * prevents the longer park. A later one leaves an unpark permit.
     */
    void pause(List<ReplicaRuntime> pass) {
        if (!awaitFollowers || !allWaiting(pass)) {
            pollAgain();
            return;
        }
        awaitCompletion(pass);
    }

    /**
     * A coordinated pass has a registered waiter and a shared readiness bit.
     * Arm under each admission lock before the final roster and event checks.
     * The leader path requires a completely idle pass. Never sleep past
     * the horizon used to vet the first replica.
     */
    void pause(List<ReplicaRuntime> pass, CompletionBatch events, boolean allowPolling) {
        if (!awaitFollowers || pass.isEmpty()) {
            if (allowPolling) {
                pause(pass);
            }
            return;
        }
        long horizon = System.nanoTime() + FOLLOWER_IO_NANOS;
        for (int i = 0; i < pass.size(); i++) {
            var replica = pass.get(i);
            if (!replica.armFollower(events, horizon)
                    && !(allowPolling && replica.armPublication(events, horizon))) {
                if (allowPolling && !events.ready()) {
                    pollAgain();
                }
                return;
            }
        }
        waiter = Thread.currentThread();
        try {
            long remaining = horizon - System.nanoTime();
            if (remaining > 0 && roster.get() == pass && !events.ready()) {
                park.accept(remaining);
            }
        } finally {
            waiter = null;
        }
    }

    /**
     * A pass that just submitted follower I/O need not run another full
     * protocol cycle to discover that every owner is blocked. Never delay
     * a leader, a collected result or a runnable sibling after progress.
     */
    void afterProgress(List<ReplicaRuntime> pass) {
        if (awaitFollowers && allWaiting(pass)) {
            awaitCompletion(pass);
        }
    }

    private void pollAgain() {
        park.accept(POLL_NANOS);
    }

    private void awaitCompletion(List<ReplicaRuntime> pass) {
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
