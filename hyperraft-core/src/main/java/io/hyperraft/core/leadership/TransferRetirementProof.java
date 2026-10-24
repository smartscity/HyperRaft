package io.hyperraft.core.leadership;

import java.util.Objects;

/**
 * Validates the association of trusted evidence that closes a ticket's future effect.
 *
 * <p>These are trusted cluster receipts, not signatures or Byzantine
 * certificates. HTTP callers never supply this value themselves.
 */
public record TransferRetirementProof(TransferTicket ticket, TransferReceipt source,
                                      TransferReceipt target, LeadershipConfirmation confirmation) {
    public TransferRetirementProof {
        Objects.requireNonNull(ticket, "ticket");
        if (source != null && !ticket.equals(source.ticket())
                || target != null && !ticket.equals(target.ticket())) {
            throw new IllegalArgumentException("retirement proof ticket mismatch");
        }
        // Each receipt is correlated with its own authenticated request by the
        // adapter. Monotonic retirement facts for one ticket remain composable
        // across recovery attempts; requiring identical nonces would strand
        // a valid proof after a lost response.
        boolean fenced = confirmation != null && confirmation.fences(ticket);
        boolean closedBeforeTrigger = source != null
                && source.kind() == TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER;
        boolean closedBoth = source != null && target != null
                && (source.kind() == TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE
                || source.kind() == TransferReceipt.Kind.SOURCE_INSTANCE_CHANGED)
                && target.kind() == TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED;
        if (!fenced && !closedBeforeTrigger && !closedBoth) {
            throw new IllegalArgumentException("insufficient retirement evidence");
        }
    }
}
