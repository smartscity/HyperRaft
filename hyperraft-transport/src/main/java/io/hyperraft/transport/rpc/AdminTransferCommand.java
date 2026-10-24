package io.hyperraft.transport.rpc;

import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import java.util.Objects;
import java.util.UUID;

/**
 * Carries the single-attempt transfer protocol without a retrying transport policy.
 *
 * <p>Budgets are durations measured locally by the receiver, never cross-machine
 * monotonic deadlines. The complete ticket remains the mutation identity.
 */
public sealed interface AdminTransferCommand extends AdminCommand {
    record Prepare(TransferIntent intent, long remainingBudget) implements AdminTransferCommand {
        public Prepare {
            Objects.requireNonNull(intent);
            if (intent.purpose() != TransferPurpose.TRANSFER) {
                throw new IllegalArgumentException("ordinary transfer intent required");
            }
            budget(remainingBudget);
        }
    }

    record Start(TransferTicket ticket, long remainingBudget) implements AdminTransferCommand {
        public Start {
            purpose(ticket, TransferPurpose.TRANSFER);
            budget(remainingBudget);
        }
    }

    record Inspect(TransferTicket ticket) implements AdminTransferCommand {
        public Inspect {
            Objects.requireNonNull(ticket);
        }
    }

    record RetireSource(TransferTicket ticket, UUID recoveryAttemptId, UUID nonce)
            implements AdminTransferCommand {
        public RetireSource {
            receipt(ticket, recoveryAttemptId, nonce);
        }
    }

    record RetireTarget(TransferTicket ticket, UUID recoveryAttemptId, UUID nonce)
            implements AdminTransferCommand {
        public RetireTarget {
            receipt(ticket, recoveryAttemptId, nonce);
        }
    }

    record Confirm(UUID nonce, long minTermExclusive, Long configurationLogIndex,
                   String configurationDigest, long remainingBudget) implements AdminTransferCommand {
        public Confirm {
            Objects.requireNonNull(nonce);
            if (minTermExclusive < 0 || (configurationLogIndex == null) != (configurationDigest == null)
                    || configurationLogIndex != null && (configurationLogIndex < 0
                    || !configurationDigest.matches("[0-9a-f]{64}"))) {
                throw new IllegalArgumentException("confirmation expectation");
            }
            budget(remainingBudget);
        }
    }

    record PrepareRevalidation(TransferTicket original, UUID recoveryAttemptId, long remainingBudget)
            implements AdminTransferCommand {
        public PrepareRevalidation {
            purpose(original, TransferPurpose.TRANSFER);
            Objects.requireNonNull(recoveryAttemptId);
            budget(remainingBudget);
        }
    }

    record Revalidate(TransferTicket ticket, long remainingBudget) implements AdminTransferCommand {
        public Revalidate {
            purpose(ticket, TransferPurpose.REVALIDATE_TERM);
            budget(remainingBudget);
        }
    }

    record InstallProof(TransferRetirementProof proof) implements AdminTransferCommand {
        public InstallProof {
            Objects.requireNonNull(proof);
        }
    }

    private static void budget(long value) {
        if (value < 1) {
            throw new IllegalArgumentException("positive transfer budget required");
        }
    }

    private static void purpose(TransferTicket ticket, TransferPurpose purpose) {
        if (Objects.requireNonNull(ticket).purpose() != purpose) {
            throw new IllegalArgumentException("wrong transfer purpose");
        }
    }

    private static void receipt(TransferTicket ticket, UUID recoveryId, UUID nonce) {
        Objects.requireNonNull(ticket);
        Objects.requireNonNull(recoveryId);
        Objects.requireNonNull(nonce);
    }
}
