package io.hyperraft.core.protocol;

import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;

/**
 * Carries a single-use ordinary transfer trigger to its exact target lifetime.
 *
 * <p>Revalidation is a local, explicitly authorized recovery action and may
 * not be disguised as a peer transfer.
 */
public record TicketedTimeoutNow(TransferTicket ticket, long barrierIndex) {
    public TicketedTimeoutNow {
        Objects.requireNonNull(ticket, "ticket");
        if (barrierIndex < 0 || ticket.purpose() != TransferPurpose.TRANSFER) {
            throw new IllegalArgumentException("invalid ticketed transfer trigger");
        }
    }
}
