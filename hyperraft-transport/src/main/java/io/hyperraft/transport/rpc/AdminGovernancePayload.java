package io.hyperraft.transport.rpc;

import io.hyperraft.core.governance.*;
import java.util.Objects;

/**
 * Distinguishes current facts, issued permission and historical step evidence.
 */
public sealed interface AdminGovernancePayload extends AdminPayload {
    record Observed(GovernanceObservation observation) implements AdminGovernancePayload {
        public Observed {
            Objects.requireNonNull(observation);
        }
    }

    record Prepared(AdminStepTicket ticket) implements AdminGovernancePayload {
        public Prepared {
            Objects.requireNonNull(ticket);
        }
    }

    record Inspected(AdminStepObservation observation) implements AdminGovernancePayload {
        public Inspected {
            Objects.requireNonNull(observation);
        }
    }

    record Retired(AdminStepRetirement retirement) implements AdminGovernancePayload {
        public Retired {
            Objects.requireNonNull(retirement);
        }
    }
}
