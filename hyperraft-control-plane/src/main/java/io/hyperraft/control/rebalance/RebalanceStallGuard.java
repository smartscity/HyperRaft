package io.hyperraft.control.rebalance;

import java.time.Duration;

/**
 * Bounds repeated identical decisions without treating them as Raft truth.
 *
 * <p>A changed action, including improved catch-up progress, starts a new
 * stage-specific window. Expiration blocks this invocation; a later
 * submission can observe and resume the actual state.
 */
final class RebalanceStallGuard {
    private RebalanceAction last;
    private long since;
    private long observationFailureSince;

    boolean observationFailureExpired(Duration timeout) {
        if (observationFailureSince == 0) {
            observationFailureSince = System.nanoTime();
            return false;
        }
        return System.nanoTime() - observationFailureSince >= timeout.toNanos();
    }

    void observed() {
        observationFailureSince = 0;
    }

    boolean expired(RebalanceAction action, Duration timeout) {
        if (!action.equals(last)) {
            last = action;
            since = System.nanoTime();
            return false;
        }
        return System.nanoTime() - since >= timeout.toNanos();
    }
}
