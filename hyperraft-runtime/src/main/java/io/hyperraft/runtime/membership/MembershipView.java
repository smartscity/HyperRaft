package io.hyperraft.runtime.membership;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Objects;

/**
 * Read-only local view of the effective rule and a Leader's transient change.
 *
 * <p>The membership comes from the durable Raft state. Operation progress is
 * diagnostic and may disappear when leadership changes. A null operation means
 * this Replica has no active Leader-owned change.
 */
public record MembershipView(GroupMembership membership, Operation operation) {
    public MembershipView {
        Objects.requireNonNull(membership, "membership");
    }

    /**
     * The step currently awaited by a Leader-owned membership change.
     */
    public enum Phase {
        VALIDATING,
        LEARNER_COMMIT,
        CATCHING_UP,
        JOINT_COMMIT,
        STABLE_COMMIT
    }

    /**
     * One immutable observation of a pending change.
     *
     * <p>Required index is the fixed replication barrier during catch-up and
     * the configuration entry index during commit phases. Match index is -1
     * when no target progress exists. Target is null when a new Leader is
     * reconciling a Joint configuration left by its predecessor.
     */
    public record Operation(Phase phase, NodeId target, long requiredIndex,
                            long matchIndex) {
        public Operation {
            Objects.requireNonNull(phase, "phase");
            if (requiredIndex < 0 || matchIndex < -1) {
                throw new IllegalArgumentException("invalid membership operation progress");
            }
        }
    }
}
