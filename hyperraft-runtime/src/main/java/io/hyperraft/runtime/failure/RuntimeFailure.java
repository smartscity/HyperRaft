package io.hyperraft.runtime.failure;

/**
 * Expected Runtime rejection semantics; transport adapters map reasons to their
 * existing statuses.
 */
public final class RuntimeFailure extends IllegalStateException {
    public enum Reason {
        NOT_LEADER, LEADERSHIP_CHANGED, BACKPRESSURE, SERVER_STOPPED, TIMEOUT, APPLY_FAILED,
        MEMBERSHIP_CHANGE_IN_PROGRESS, NOT_MEMBER, NOT_LEARNER, NOT_VOTER,
        TARGET_NOT_CAUGHT_UP, INVALID_MEMBERSHIP, INSUFFICIENT_VOTERS,
        LEADERSHIP_TRANSFER_REQUIRED, LEADERSHIP_TRANSFER_IN_PROGRESS,
        INVALID_TRANSFER_TARGET
    }

    private final Reason reason;

    public RuntimeFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
