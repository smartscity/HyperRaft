package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.rebalance.RebalanceAction;
import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.CommittedRemoval;
import java.util.UUID;

/**
 * Converts one selected pure-planner action into exact owner-bound immutable input.
 */
final class RebalanceStepFactory {
    private RebalanceStepFactory() {}

    static AdminStepIntent create(UUID authority, UUID operation, RebalanceSnapshot snapshot,
                                  RebalanceAction.Mutation action) {
        var leader = snapshot.leader();
        if (action instanceof RebalanceAction.EnsureReplica ensure) {
            if (leader.genesis() == null) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
            }
            return hosting(authority, operation, snapshot, ensure.nodeId(),
                    new AdminStepInput.Ensure(leader.genesis(), leader.membership().configurationLogIndex()));
        }
        if (action instanceof RebalanceAction.DestroyReplica destroy) {
            var proof = leader.confirmation();
            var removal = new CommittedRemoval(leader.groupId(), destroy.nodeId(), leader.membership(),
                    proof.readIndex(), leader.nodeId(), proof.term());
            return hosting(authority, operation, snapshot, destroy.nodeId(), new AdminStepInput.Destroy(removal, proof));
        }
        var input = switch (action) {
            case RebalanceAction.AddLearner change -> member(AdminStepInput.Change.ADD_LEARNER, change.nodeId());
            case RebalanceAction.AddVoter change -> member(AdminStepInput.Change.ADD_VOTER, change.nodeId());
            case RebalanceAction.RemoveVoter change -> member(AdminStepInput.Change.REMOVE_VOTER, change.nodeId());
            case RebalanceAction.RemoveLearner change -> member(AdminStepInput.Change.REMOVE_LEARNER, change.nodeId());
            case RebalanceAction.ReplaceVoter change -> new AdminStepInput.Membership(
                    AdminStepInput.Change.REPLACE_VOTER, change.target(), change.source(), change.retainSourceAsLearner());
            default -> throw new IllegalArgumentException("action is not an Admin step");
        };
        var receiver = input.needsReceiver() ? snapshot.nodes().get(input.target()).replicaIncarnation() : null;
        if (input.needsReceiver() && receiver == null) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        var proof = leader.confirmation();
        return new AdminStepIntent(authority, operation, UUID.randomUUID(), leader.clusterId(), leader.groupId(),
                leader.nodeId(), proof.incarnation().value(), new AdminStepVersions.Membership(
                proof.term(), proof.configurationLogIndex(), proof.configurationDigest(), receiver), input);
    }

    private static AdminStepInput.Membership member(AdminStepInput.Change change, NodeId node) {
        return new AdminStepInput.Membership(change, node, null, false);
    }

    private static AdminStepIntent hosting(UUID authority, UUID operation, RebalanceSnapshot snapshot,
                                           NodeId node, AdminStepInput input) {
        var owner = snapshot.nodes().get(node);
        return new AdminStepIntent(authority, operation, UUID.randomUUID(), owner.clusterId(), owner.groupId(),
                node, owner.nodeIncarnation(), owner.hosting(), input);
    }

    /**
     * Rechecks the owner and receiver lifetime immediately before the single Start.
     */
    static void verifyDispatch(AdminStepIntent intent, RebalanceSnapshot current) {
        if (intent.expectedVersions() instanceof AdminStepVersions.Membership membership) {
            var leader = current.leader();
            var proof = leader.confirmation();
            var input = (AdminStepInput.Membership) intent.actionInput();
            if (!leader.nodeId().equals(intent.issuerNodeId())
                    || !leader.replicaIncarnation().value().equals(intent.issuerIncarnation())
                    || proof.term() != membership.term()
                    || proof.configurationLogIndex() != membership.configurationLogIndex()
                    || !proof.configurationDigest().equals(membership.membershipDigest())
                    || input.needsReceiver()
                    && !membership.targetIncarnation().equals(current.nodes().get(input.target()).replicaIncarnation())) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
            }
        } else {
            var node = current.nodes().get(intent.issuerNodeId());
            if (!node.nodeIncarnation().equals(intent.issuerIncarnation())
                    || !node.hosting().equals(intent.expectedVersions()) || node.cleanupPending()) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
            }
        }
    }
}
