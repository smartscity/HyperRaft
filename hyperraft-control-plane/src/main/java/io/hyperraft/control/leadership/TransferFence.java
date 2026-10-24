package io.hyperraft.control.leadership;

import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;
import java.util.UUID;

/**
 * Stores compact retirement facts associated by the containing intent's exact ticket.
 *
 * <p>Reconstructing a proof invokes the Core evidence validator. A nonce is
 * checked against its RPC before admission; persisted facts remain valid across
 * later read-only recovery attempts. These values never come from HTTP input.
 */
public record TransferFence(Receipt source, Receipt target,
                            LeadershipConfirmation confirmation, String confirmedAt) {
    public TransferFence {
        if (source != null && !TransferResponseVerifier.sourceKind(source.kind())
                || target != null && !TransferResponseVerifier.targetKind(target.kind())) {
            throw new IllegalArgumentException("retirement endpoint kind mismatch");
        }
        if ((confirmation == null) != (confirmedAt == null)) {
            throw new IllegalArgumentException("confirmation time missing");
        }
        if (confirmedAt != null) {
            java.time.Instant.parse(confirmedAt);
        }
    }

    public TransferFence(Receipt source, Receipt target, LeadershipConfirmation confirmation) {
        this(source, target, confirmation, confirmation == null ? null : java.time.Instant.now().toString());
    }

    public static TransferFence empty() {
        return new TransferFence(null, null, null);
    }

    public TransferRetirementProof proof(TransferTicket ticket) {
        return proof(ticket, null);
    }

    public TransferRetirementProof proof(TransferTicket ticket, LeadershipConfirmation shared) {
        if (ticket == null) {
            return null;
        }
        var evidence = shared != null && (confirmation == null || shared.term() > confirmation.term())
                ? shared : confirmation;
        try {
            return new TransferRetirementProof(ticket, source == null ? null : source.bind(ticket),
                    target == null ? null : target.bind(ticket), evidence);
        } catch (IllegalArgumentException insufficient) {
            return null;
        }
    }

    public TransferFence withSource(TransferReceipt receipt, TransferTicket ticket) {
        requireTicket(receipt, ticket);
        return new TransferFence(Receipt.from(receipt), target, confirmation, confirmedAt);
    }

    public TransferFence withTarget(TransferReceipt receipt, TransferTicket ticket) {
        requireTicket(receipt, ticket);
        return new TransferFence(source, Receipt.from(receipt), confirmation, confirmedAt);
    }

    public TransferFence withConfirmation(LeadershipConfirmation evidence) {
        return new TransferFence(source, target, Objects.requireNonNull(evidence));
    }

    private static void requireTicket(TransferReceipt receipt, TransferTicket ticket) {
        if (!receipt.ticket().equals(ticket)) {
            throw new IllegalArgumentException("receipt belongs to a different ticket");
        }
    }

    public record Receipt(UUID recoveryAttemptId, UUID nonce, TransferReceipt.Kind kind) {
        public Receipt {
            Objects.requireNonNull(recoveryAttemptId);
            Objects.requireNonNull(nonce);
            Objects.requireNonNull(kind);
        }

        static Receipt from(TransferReceipt receipt) {
            return new Receipt(receipt.recoveryAttemptId(), receipt.nonce(), receipt.kind());
        }

        TransferReceipt bind(TransferTicket ticket) {
            return new TransferReceipt(ticket, recoveryAttemptId, nonce, kind);
        }
    }
}
