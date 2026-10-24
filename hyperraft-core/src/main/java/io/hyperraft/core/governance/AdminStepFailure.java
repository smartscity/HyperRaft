package io.hyperraft.core.governance;

import java.util.Objects;

/**
 * Typed rejection from a governed step owner, independent of transport exceptions.
 */
public final class AdminStepFailure extends RuntimeException {
    public enum Reason {
        AUTHORITY_MISMATCH,
        STEP_BUSY,
        STEP_RETIRED,
        PRECONDITION_CHANGED,
        INSTANCE_CHANGED,
        ACCEPTED_PENDING,
        EVIDENCE_UNAVAILABLE,
        STORAGE_UNAVAILABLE,
        CAPABILITY_NOT_AVAILABLE,
        BACKPRESSURE,
        DEADLINE_EXCEEDED,
        CONTROL_STOPPED,
        INVALID_TICKET,
        UPGRADE_REQUIRED
    }

    private final Reason reason;

    public AdminStepFailure(Reason reason) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
