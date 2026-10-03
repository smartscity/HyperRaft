package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import java.util.Objects;

/**
 * Diagnostic snapshot of one Group operation, never a Raft safety authority.
 *
 * <p>The actual observation and action may be stale as soon as this value is
 * returned. A retry always obtains a new observation from the administration
 * port and ignores this phase when making protocol decisions.
 */
public record RebalanceStatus(GroupPlacementTarget target, Phase phase,
                              RebalanceObservation actual, RebalanceAction action,
                              RebalanceFailure.Reason lastError) {
    public enum Phase {
        OBSERVING,
        ACTING,
        WAITING,
        COMPLETED,
        BLOCKED,
        FAILED
    }

    public RebalanceStatus {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(phase, "phase");
    }
}
