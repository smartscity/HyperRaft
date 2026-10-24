package io.hyperraft.core.leadership;

import java.util.Objects;

/**
 * Reports retained transfer facts without inventing a historical outcome.
 */
public record TransferObservation(TransferTicket ticket, Phase phase, Reason reason,
                                  Long barrierIndex, TransferReceipt retirement) {
    public enum Phase {
        PREPARED, CATCHING_UP, TRIGGER_DISPATCHED, RETIRED_AWAITING_PROOF,
        CLOSED, TARGET_CONSUMED, TARGET_RETIRED, UNKNOWN
    }

    public enum Reason {
        OBSERVED, INSTANCE_CHANGED, HISTORY_UNAVAILABLE
    }

    public TransferObservation {
        Objects.requireNonNull(ticket, "ticket");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(reason, "reason");
        if (barrierIndex != null && barrierIndex < 0
                || retirement != null && !ticket.equals(retirement.ticket())) {
            throw new IllegalArgumentException("invalid transfer observation");
        }
    }
}
