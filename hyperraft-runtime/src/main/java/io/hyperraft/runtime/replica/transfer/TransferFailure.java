package io.hyperraft.runtime.replica.transfer;

import java.util.Objects;

/**
 * Provides typed transfer rejection without interpreting exception text.
 */
public final class TransferFailure extends RuntimeException {
    public enum Reason {
        TRANSFER_API_UPGRADE_REQUIRED,
        PRECONDITION_CHANGED,
        TICKET_EXPIRED,
        TICKET_RETIRED,
        INSTANCE_CHANGED,
        TRIGGER_CONSUMED,
        OPERATION_CONFLICT,
        NO_QUORUM_EVIDENCE,
        INVALID_TICKET,
        UNKNOWN_OUTCOME
    }

    private final Reason reason;

    public TransferFailure(Reason reason) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
