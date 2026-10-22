package io.hyperraft.core.governance;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.MembershipDigest;
import java.util.Objects;

/**
 * Closed set of immutable inputs accepted by governed lifecycle owners.
 *
 * <p>Inputs contain no arbitrary command callback or plan algorithm. Trusted
 * Control carries quorum evidence for removal; it is never supplied by a browser.
 */
public sealed interface AdminStepInput {
    AdminStepAction action();

    /**
     * Membership intent interpreted by the existing Raft membership owner.
     */
    record Membership(Change change, NodeId target, NodeId source,
                      boolean retainSourceAsLearner) implements AdminStepInput {
        public Membership {
            Objects.requireNonNull(change, "change");
            Objects.requireNonNull(target, "target");
            CanonicalGovernanceEncoding.identity(target.value());
            if (change == Change.REPLACE_VOTER) {
                Objects.requireNonNull(source, "source");
                CanonicalGovernanceEncoding.identity(source.value());
                if (source.equals(target)) {
                    throw new IllegalArgumentException("replacement source equals target");
                }
            } else if (source != null || retainSourceAsLearner) {
                throw new IllegalArgumentException("source fields require replacement");
            }
        }

        @Override
        public AdminStepAction action() {
            return AdminStepAction.MEMBERSHIP;
        }

        public boolean needsReceiver() {
            return change != Change.REMOVE_VOTER && change != Change.REMOVE_LEARNER;
        }
    }

    /**
     * Verified genesis seed and a committed configuration floor for a joining Replica.
     */
    record Ensure(GroupMembershipConfig seed, long admissionAfterConfigurationIndex) implements AdminStepInput {
        public Ensure {
            Objects.requireNonNull(seed, "seed");
            bounded(seed);
            if (admissionAfterConfigurationIndex < 0) {
                throw new IllegalArgumentException("negative admission floor");
            }
        }

        public Ensure(GroupMembershipConfig seed) {
            this(seed, 0);
        }

        @Override
        public AdminStepAction action() {
            return AdminStepAction.ENSURE_REPLICA;
        }
    }

    /**
     * Quorum-confirmed removal required before local data can be tombstoned.
     */
    record Destroy(CommittedRemoval removal, LeadershipConfirmation confirmation)
            implements AdminStepInput {
        public Destroy {
            Objects.requireNonNull(removal, "removal");
            Objects.requireNonNull(confirmation, "confirmation");
            bounded(new GroupMembershipConfig(removal.membership().configuration().voters(),
                    removal.membership().configuration().learners()));
            if (!removal.groupId().equals(confirmation.groupId())
                    || !removal.leader().equals(confirmation.leaderId())
                    || removal.leaderTerm() != confirmation.term()
                    || removal.readIndex() != confirmation.readIndex()
                    || removal.membership().configurationLogIndex() != confirmation.configurationLogIndex()
                    || !MembershipDigest.of(removal.membership()).equals(confirmation.configurationDigest())) {
                throw new IllegalArgumentException("removal and quorum evidence disagree");
            }
        }

        @Override
        public AdminStepAction action() {
            return AdminStepAction.DESTROY_REPLICA;
        }
    }

    enum Change {
        ADD_LEARNER,
        REMOVE_LEARNER,
        PROMOTE_LEARNER,
        ADD_VOTER,
        REMOVE_VOTER,
        REPLACE_VOTER
    }

    private static void bounded(GroupMembershipConfig membership) {
        if (membership.participants().size() > 256) {
            throw new IllegalArgumentException("too many governed members");
        }
        membership.participants().forEach(node -> CanonicalGovernanceEncoding.identity(node.value()));
    }
}
