package io.hyperraft.control.rebalance.plan;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import java.util.Objects;

/**
 * Owns the monotonic prepare, ticket and single-send lifecycle of one S2 action.
 *
 * <p>Only Prepared grants a transition to Sent. A resumed attempt cannot turn
 * Sent into Prepared, even if it suspects that the transport never sent bytes.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RebalanceStep.Preparing.class, name = "PREPARE_INTENT"),
        @JsonSubTypes.Type(value = RebalanceStep.Prepared.class, name = "PREPARED"),
        @JsonSubTypes.Type(value = RebalanceStep.Sent.class, name = "SEND_INTENT"),
        @JsonSubTypes.Type(value = RebalanceStep.Settled.class, name = "SETTLED")
})
public sealed interface RebalanceStep {
    AdminStepIntent intent();

    default AdminStepTicket ticket() {
        return null;
    }

    default boolean mayHaveBeenSent() {
        return false;
    }

    default boolean safeToClose() {
        return !mayHaveBeenSent();
    }

    record Preparing(AdminStepIntent intent) implements RebalanceStep {
        public Preparing {
            Objects.requireNonNull(intent);
        }

        public Prepared prepared(AdminStepTicket ticket) {
            return new Prepared(intent, ticket);
        }
    }

    record Prepared(AdminStepIntent intent, AdminStepTicket ticket) implements RebalanceStep {
        public Prepared {
            matching(intent, ticket);
        }

        public Sent consume() {
            return new Sent(intent, ticket);
        }
    }

    record Sent(AdminStepIntent intent, AdminStepTicket ticket) implements RebalanceStep {
        public Sent {
            matching(intent, ticket);
        }

        @Override
        public boolean mayHaveBeenSent() {
            return true;
        }
    }

    record Settled(AdminStepIntent intent, AdminStepTicket ticket,
                   boolean mayHaveBeenSent, RebalanceStepEvidence evidence) implements RebalanceStep {
        public Settled {
            matching(intent, ticket);
            Objects.requireNonNull(evidence);
            if (!evidence.owner().ticket().equals(ticket) || !evidence.safeToClose()) {
                throw new IllegalArgumentException("step has not safely settled");
            }
        }

        @Override
        public boolean safeToClose() {
            return true;
        }
    }

    private static void matching(AdminStepIntent intent, AdminStepTicket ticket) {
        if (!Objects.requireNonNull(ticket).matches(Objects.requireNonNull(intent))) {
            throw new IllegalArgumentException("ticket differs from durable preparation");
        }
    }
}
