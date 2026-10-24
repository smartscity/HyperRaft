package io.hyperraft.transport.rpc;

import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import java.util.Objects;
import java.util.UUID;

/**
 * Carries v7 bounded, non-retrying preparation, consumption and evidence requests.
 */
public sealed interface AdminGovernanceCommand extends AdminCommand {
    record Observe(UUID nonce, long remainingBudget) implements AdminGovernanceCommand {
        public Observe {
            Objects.requireNonNull(nonce);
            budget(remainingBudget);
        }
    }

    record Prepare(AdminStepIntent intent, long remainingBudget) implements AdminGovernanceCommand {
        public Prepare {
            Objects.requireNonNull(intent);
            budget(remainingBudget);
        }
    }

    record Start(AdminStepTicket ticket, long remainingBudget) implements AdminGovernanceCommand {
        public Start {
            Objects.requireNonNull(ticket);
            budget(remainingBudget);
        }
    }

    record Inspect(AdminStepTicket ticket, UUID nonce, long remainingBudget) implements AdminGovernanceCommand {
        public Inspect {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(nonce);
            budget(remainingBudget);
        }
    }

    record Retire(AdminStepTicket ticket, UUID recoveryAttemptId, UUID nonce, long remainingBudget)
            implements AdminGovernanceCommand {
        public Retire {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(recoveryAttemptId);
            Objects.requireNonNull(nonce);
            budget(remainingBudget);
        }
    }

    private static void budget(long value) {
        if (value < 1) {
            throw new IllegalArgumentException("positive governance budget required");
        }
    }
}
