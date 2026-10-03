package io.hyperraft.control.rebalance;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.GroupId;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletionStage;

/**
 * One action inferred from the latest actual Group state and immutable target.
 *
 * <p>An executor may dispatch only one action before observing actual state
 * again. These values do not certify that an earlier RPC succeeded or that a
 * previous phase remains current.
 */
public sealed interface RebalanceAction permits RebalanceAction.Mutation,
        RebalanceAction.Wait, RebalanceAction.Complete {

    /**
     * A one-shot side effect delegated to its owning administration port.
     */
    sealed interface Mutation extends RebalanceAction permits RebalanceAction.EnsureReplica,
        RebalanceAction.AddLearner, RebalanceAction.AddVoter,
        RebalanceAction.ReplaceVoter, RebalanceAction.RemoveVoter,
        RebalanceAction.TransferLeadership, RebalanceAction.RemoveLearner,
        RebalanceAction.DestroyReplica {
        CompletionStage<Void> perform(GroupId groupId, RebalanceAdministration administration);

        Duration timeout(RebalanceExecutionPolicy policy);
    }

    /** Creates the target Group Replica through the lifecycle owner. */
    record EnsureReplica(NodeId nodeId) implements Mutation {
        public EnsureReplica {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.ensureReplica(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.replicaTimeout();
        }
    }

    /** Admits an existing Replica as a nonvoting replication participant. */
    record AddLearner(NodeId nodeId) implements Mutation {
        public AddLearner {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.addLearner(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.membershipTimeout();
        }
    }

    /** Promotes a staged Learner when the actual voter set is underfull. */
    record AddVoter(NodeId nodeId) implements Mutation {
        public AddVoter {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.addVoter(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.membershipTimeout();
        }
    }

    /** Replaces exactly one Voter through the Membership administration port. */
    record ReplaceVoter(NodeId source, NodeId target, boolean retainSourceAsLearner)
            implements Mutation {
        public ReplaceVoter {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(target, "target");
            if (source.equals(target)) {
                throw new IllegalArgumentException("replacement requires distinct Nodes");
            }
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.replaceVoter(groupId, source, target,
                    retainSourceAsLearner);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.membershipTimeout();
        }
    }

    /** Removes one surplus Voter through the Membership administration port. */
    record RemoveVoter(NodeId nodeId) implements Mutation {
        public RemoveVoter {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.removeVoter(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.membershipTimeout();
        }
    }

    /** Transfers away from a Leader before that Voter is removed. */
    record TransferLeadership(NodeId source, NodeId target) implements Mutation {
        public TransferLeadership {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(target, "target");
            if (source.equals(target)) {
                throw new IllegalArgumentException("transfer requires distinct Nodes");
            }
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.transferLeadership(groupId, target);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.leadershipTimeout();
        }
    }

    /** Removes a surplus Learner only after desired Learners are ready. */
    record RemoveLearner(NodeId nodeId) implements Mutation {
        public RemoveLearner {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.removeLearner(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.membershipTimeout();
        }
    }

    /** Cleans an orphan Replica through the lifecycle owner. */
    record DestroyReplica(NodeId nodeId) implements Mutation {
        public DestroyReplica {
            Objects.requireNonNull(nodeId, "nodeId");
        }

        @Override
        public CompletionStage<Void> perform(GroupId groupId,
                                             RebalanceAdministration administration) {
            return administration.destroyReplica(groupId, nodeId);
        }

        @Override
        public Duration timeout(RebalanceExecutionPolicy policy) {
            return policy.replicaTimeout();
        }
    }

    /**
     * Reports why no mutation is safe with the current observation.
     *
     * <p>Required and match indices are meaningful only for CATCH_UP. They
     * come directly from the current Leader observation and are not retained
     * as independent replication progress.
     */
    record Wait(Reason reason, NodeId nodeId, long requiredIndex, long matchIndex)
            implements RebalanceAction {
        public enum Reason {
            MEMBERSHIP_CHANGE,
            LEADER_UNAVAILABLE,
            CATCH_UP,
            TRANSFER_TARGET_UNAVAILABLE,
            CLEANUP_BUSY
        }

        public Wait {
            Objects.requireNonNull(reason, "reason");
            if (requiredIndex < -1 || matchIndex < -1) {
                throw new IllegalArgumentException("wait indices");
            }
        }

        public static Wait forReason(Reason reason) {
            return new Wait(reason, null, -1, -1);
        }
    }

    /** Stable Membership and the hosted Replica set equal the target. */
    record Complete() implements RebalanceAction {}
}
