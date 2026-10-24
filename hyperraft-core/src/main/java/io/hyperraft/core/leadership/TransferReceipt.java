package io.hyperraft.core.leadership;

import java.util.Objects;
import java.util.UUID;

/**
 * Correlates an owner observation or retirement response with one exact ticket.
 *
 * <p>A missing lifetime or compressed history never becomes evidence that
 * the owner did not send or consume an election trigger.
 */
public record TransferReceipt(TransferTicket ticket, UUID recoveryAttemptId,
                              UUID nonce, Kind kind) {
    public enum Kind {
        SOURCE_CLOSED_NO_TRIGGER,
        SOURCE_CLOSED_TRIGGER_POSSIBLE,
        SOURCE_INSTANCE_CHANGED,
        TARGET_CLOSED_NOT_CONSUMED,
        TARGET_CONSUMED,
        TARGET_INSTANCE_CHANGED,
        RETIRED_UNKNOWN_HISTORY
    }

    public TransferReceipt {
        Objects.requireNonNull(ticket, "ticket");
        Objects.requireNonNull(recoveryAttemptId, "recoveryAttemptId");
        Objects.requireNonNull(nonce, "nonce");
        Objects.requireNonNull(kind, "kind");
    }
}
