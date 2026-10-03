package io.hyperraft.control.rebalance;

import java.util.Objects;

/**
 * Typed rejection at the Rebalance calculation boundary.
 */
public final class RebalanceFailure extends IllegalStateException {
    public enum Reason {
        INVALID_TARGET,
        INVALID_ACTUAL_MEMBERSHIP,
        TARGET_UNAVAILABLE,
        TARGET_CHANGED,
        BACKPRESSURE,
        NOT_LEADER,
        LEADERSHIP_CHANGED,
        MEMBERSHIP_CHANGE_IN_PROGRESS,
        MEMBERSHIP_CONFLICT,
        LEADERSHIP_TRANSFER_FAILED,
        REPLICA_CREATE_FAILED,
        REPLICA_REMOVE_FAILED,
        REPLICA_BUSY,
        TIMEOUT,
        SERVER_STOPPED,
        INTERNAL_FAILURE
    }

    private final Reason reason;

    public RebalanceFailure(Reason reason) {
        super(Objects.requireNonNull(reason, "reason").name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
