package io.hyperraft.control.rebalance.plan;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.hyperraft.control.leadership.LeadershipTransferIntent;
import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.Objects;
import java.util.UUID;

/**
 * Holds exactly one active action or observation boundary for the current Group.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
@JsonSubTypes({
        @JsonSubTypes.Type(value = RebalanceStage.Ready.class, name = "READY"),
        @JsonSubTypes.Type(value = RebalanceStage.CatchingUp.class, name = "CATCHING_UP"),
        @JsonSubTypes.Type(value = RebalanceStage.Admin.class, name = "ADMIN_STEP"),
        @JsonSubTypes.Type(value = RebalanceStage.Transfer.class, name = "TRANSFER")
})
public sealed interface RebalanceStage {
    boolean safeToClose();

    record Ready() implements RebalanceStage {
        @Override
        public boolean safeToClose() {
            return true;
        }
    }

    /**
     * Fixes the catch-up barrier once; ongoing writes do not keep moving it away.
     */
    record CatchingUp(long barrier, java.util.List<Receiver> receivers,
                      long configurationLogIndex, String membershipDigest) implements RebalanceStage {
        public CatchingUp {
            CanonicalGovernanceEncoding.requireDigest(membershipDigest);
            receivers = java.util.List.copyOf(receivers);
            if (barrier < configurationLogIndex || configurationLogIndex < 0 || receivers.isEmpty()
                    || receivers.size() > 256
                    || receivers.stream().map(Receiver::nodeId).distinct().count() != receivers.size()) {
                throw new IllegalArgumentException("invalid catch-up barrier");
            }
        }

        @Override
        public boolean safeToClose() {
            return true;
        }
    }

    record Receiver(String nodeId, UUID incarnation) {
        public Receiver {
            CanonicalGovernanceEncoding.identity(nodeId);
            Objects.requireNonNull(incarnation);
        }
    }

    record Admin(RebalanceStep step) implements RebalanceStage {
        public Admin {
            Objects.requireNonNull(step);
        }

        @Override
        public boolean safeToClose() {
            return step.safeToClose();
        }
    }

    /**
     * Predetermines the S1 child before registration and retains its immutable proof.
     *
     * <p>A missing child proof is conservative. The executor must inspect the
     * trusted S1 journal; absence of the reference's child can then be resolved
     * explicitly without claiming that a recorded child did not send.
     */
    record Transfer(UUID childId, String target, LeadershipTransferIntent proof,
                    boolean childAbsent) implements RebalanceStage {
        public Transfer {
            Objects.requireNonNull(childId);
            CanonicalGovernanceEncoding.identity(target);
            if (proof != null && (childAbsent || !proof.identity().operationId().equals(childId)
                    || !proof.identity().target().value().equals(target))) {
                throw new IllegalArgumentException("S1 child association mismatch");
            }
        }

        @Override
        public boolean safeToClose() {
            return childAbsent || proof != null && proof.released();
        }
    }
}
