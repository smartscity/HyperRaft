package io.hyperraft.runtime.precompute;

/**
 * Distinguishes known pre-submission rejection from an ambiguous accepted write.
 */
public final class PrecomputationFailure extends IllegalStateException {
    public enum Reason {
        BACKPRESSURE, NOT_LEADER, TIMEOUT, STOPPED, PREPARATION_FAILED, UNKNOWN_OUTCOME
    }

    private final Reason reason;

    public PrecomputationFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
