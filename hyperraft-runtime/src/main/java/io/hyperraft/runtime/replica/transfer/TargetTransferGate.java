package io.hyperraft.runtime.replica.transfer;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIdentity;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.core.leadership.TransferObservation;
import java.util.Objects;
import java.util.UUID;

/**
 * Consumes or retires a target trigger before election starts, using constant space.
 *
 * <p>The Replica serial owner calls this after checking committed Stable
 * membership and the fixed log barrier. Term and current Leader arguments
 * must come from the Election owner, never from an Admin request.
 */
public final class TargetTransferGate {
    private final ReplicaIdentity identity;
    private Window window;

    public TargetTransferGate(ReplicaIdentity identity) {
        this.identity = Objects.requireNonNull(identity);
    }

    /**
     * Claims a ticket once before persisting self-vote or emitting Vote requests.
     */
    public void consume(TransferTicket ticket, long currentTerm, NodeId leaderId) {
        validate(ticket, currentTerm, leaderId);
        Window current = window(ticket);
        validateRetainedTicket(ticket, current);
        if (ticket.sequence() <= current.retiredSequence()) {
            throw new TransferFailure(ticket.equals(current.consumed())
                    ? TransferFailure.Reason.TRIGGER_CONSUMED : TransferFailure.Reason.TICKET_RETIRED);
        }
        window = new Window(ticket.sourceTerm(), ticket.sourceNodeId(),
                ticket.sourceIncarnation().value(), ticket.sequence(), ticket, current.lastRetired());
    }

    /**
     * Retires delayed triggers atomically with checking whether this one was consumed.
     */
    public TransferReceipt retire(TransferTicket ticket, UUID recoveryId, UUID nonce,
                                   long currentTerm, NodeId leaderId) {
        validateResource(ticket);
        if (!identity.incarnation().equals(ticket.targetIncarnation())) {
            return new TransferReceipt(ticket, recoveryId, nonce,
                    TransferReceipt.Kind.TARGET_INSTANCE_CHANGED);
        }
        if (window != null && ticket.equals(window.consumed())) {
            return new TransferReceipt(ticket, recoveryId, nonce, TransferReceipt.Kind.TARGET_CONSUMED);
        }
        if (window != null && window.lastRetired() != null
                && ticket.equals(window.lastRetired().ticket())) {
            var receipt = new TransferReceipt(ticket, recoveryId, nonce,
                    TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED);
            window = new Window(window.term(), window.source(), window.sourceIncarnation(),
                    window.retiredSequence(), window.consumed(), receipt);
            return receipt;
        }
        validate(ticket, currentTerm, leaderId);
        Window current = window(ticket);
        validateRetainedTicket(ticket, current);
        if (ticket.sequence() <= current.retiredSequence()) {
            // Compacted details cannot prove that an older ticket was never consumed.
            return new TransferReceipt(ticket, recoveryId, nonce,
                    TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY);
        }
        var receipt = new TransferReceipt(ticket, recoveryId, nonce,
                TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED);
        window = new Window(ticket.sourceTerm(), ticket.sourceNodeId(),
                ticket.sourceIncarnation().value(), ticket.sequence(), current.consumed(), receipt);
        return receipt;
    }

    /**
     * Reads the bounded consumption/retirement evidence without changing term or vote.
     */
    public TransferObservation inspect(TransferTicket ticket) {
        validateResource(ticket);
        if (!identity.incarnation().equals(ticket.targetIncarnation())) {
            return new TransferObservation(ticket, TransferObservation.Phase.UNKNOWN,
                    TransferObservation.Reason.INSTANCE_CHANGED, null, null);
        }
        if (window != null && ticket.equals(window.consumed())) {
            return new TransferObservation(ticket, TransferObservation.Phase.TARGET_CONSUMED,
                    TransferObservation.Reason.OBSERVED, null, null);
        }
        if (window != null && window.lastRetired() != null
                && ticket.equals(window.lastRetired().ticket())) {
            return new TransferObservation(ticket, TransferObservation.Phase.TARGET_RETIRED,
                    TransferObservation.Reason.OBSERVED, null, window.lastRetired());
        }
        return new TransferObservation(ticket, TransferObservation.Phase.UNKNOWN,
                TransferObservation.Reason.HISTORY_UNAVAILABLE, null, null);
    }

    private Window window(TransferTicket ticket) {
        if (window == null || ticket.sourceTerm() > window.term()) {
            window = new Window(ticket.sourceTerm(), ticket.sourceNodeId(),
                    ticket.sourceIncarnation().value(), 0, null, null);
        }
        if (ticket.sourceTerm() != window.term() || !ticket.sourceNodeId().equals(window.source())
                || !ticket.sourceIncarnation().value().equals(window.sourceIncarnation())) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
        return window;
    }

    private void validate(TransferTicket ticket, long currentTerm, NodeId leaderId) {
        validateResource(ticket);
        if (!identity.incarnation().equals(ticket.targetIncarnation())) {
            throw new TransferFailure(TransferFailure.Reason.INSTANCE_CHANGED);
        }
        if (ticket.sourceTerm() != currentTerm || !ticket.sourceNodeId().equals(leaderId)) {
            throw new TransferFailure(TransferFailure.Reason.PRECONDITION_CHANGED);
        }
    }

    private void validateResource(TransferTicket ticket) {
        if (!identity.contains(ticket) || !identity.nodeId().equals(ticket.targetNodeId())) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
    }

    private static void validateRetainedTicket(TransferTicket ticket, Window current) {
        TransferTicket retired = current.lastRetired() == null ? null : current.lastRetired().ticket();
        TransferTicket consumed = current.consumed();
        if (retired != null && retired.sequence() == ticket.sequence() && !retired.equals(ticket)
                || consumed != null && consumed.sequence() == ticket.sequence()
                && !consumed.equals(ticket)) {
            throw new TransferFailure(TransferFailure.Reason.INVALID_TICKET);
        }
    }

    private record Window(long term, NodeId source, UUID sourceIncarnation,
                          long retiredSequence, TransferTicket consumed, TransferReceipt lastRetired) {}
}
