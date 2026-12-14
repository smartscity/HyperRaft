package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.placement.PlacementTopology;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * Calculates the next safe Group migration action from fresh actual state.
 *
 * <p>This pure policy never chooses a new placement, invokes Raft, creates a
 * Replica, or retains a workflow step. It prepares one Voter at a time as a
 * caught-up Learner and chooses a non-Leader source where possible. The
 * Membership owner must recheck its own catch-up barrier before changing the
 * voter set because the observation may become stale after this call.
 */
public final class RebalancePlanner {
    private static final Comparator<NodeId> NODE_ORDER = Comparator.comparing(NodeId::value);
    private final PlacementTopology topology;

    /**
     * Retains the original placement order for inventories without zone policies.
     */
    public RebalancePlanner() {
        this(PlacementTopology.NONE);
    }

    /**
     * Uses the immutable topology bound to the planning inventory.
     */
    public RebalancePlanner(PlacementTopology topology) {
        this.topology = Objects.requireNonNull(topology, "topology");
    }

    /**
     * Returns one command, wait reason, or final verification result.
     *
     * <p>The caller must reobserve after any command completion, timeout, or
     * ambiguous response. An incomplete or unavailable target fails without
     * substituting another Node.
     */
    public RebalanceAction next(RebalanceObservation actual, GroupPlacementTarget target) {
        return next(actual, target, ignored -> actual.commitIndex());
    }

    /**
     * Uses caller-owned fixed catch-up barriers for an unchanged configuration sample.
     *
     * <p>The caller validates receiver incarnations and configuration identity.
     * Raft still establishes and checks its own barrier before voter promotion.
     */
    public RebalanceAction next(RebalanceObservation actual, GroupPlacementTarget target,
                                ToLongFunction<NodeId> catchUpBarrier) {
        Objects.requireNonNull(actual, "actual");
        Objects.requireNonNull(target, "target");
        validate(actual, target);
        if (!(actual.membership().configuration() instanceof StableMembership stable)
                || actual.membershipChangeInProgress()
                || actual.membership().configurationLogIndex() > actual.commitIndex()) {
            return RebalanceAction.Wait.forReason(RebalanceAction.Wait.Reason.MEMBERSHIP_CHANGE);
        }

        GroupMembershipConfig current = stable.members();
        var transition = VoterTransition.next(current, target, actual.leader(), topology.policy(actual.groupId()));
        if (transition.isEmpty()
                && current.learners().equals(target.learners())
                && actual.hostedNodes().equals(target.nodes())) {
            return new RebalanceAction.Complete();
        }
        if (actual.leader() == null || !current.voters().contains(actual.leader())) {
            return RebalanceAction.Wait.forReason(RebalanceAction.Wait.Reason.LEADER_UNAVAILABLE);
        }

        if (transition.isPresent()) {
            return prepareTransition(actual, target, current, transition.orElseThrow(), catchUpBarrier);
        }
        return reconcileReplicas(actual, target, current, catchUpBarrier);
    }

    private RebalanceAction reconcileReplicas(RebalanceObservation actual, GroupPlacementTarget target,
                                               GroupMembershipConfig current, ToLongFunction<NodeId> catchUpBarrier) {
        NodeId missingLearner = firstDifference(target.learners(), current.learners());
        if (missingLearner != null) {
            return prepareLearner(actual, missingLearner, catchUpBarrier);
        }
        for (NodeId learner : target.learners().stream().sorted(NODE_ORDER).toList()) {
            RebalanceAction preparation = prepareLearner(actual, learner, catchUpBarrier);
            if (preparation != null) {
                return preparation;
            }
        }
        NodeId surplusLearner = firstDifference(current.learners(), target.learners());
        if (surplusLearner != null) {
            return new RebalanceAction.RemoveLearner(surplusLearner);
        }
        NodeId absentTarget = target.nodes().stream()
                .filter(id -> !actual.require(id).hosted())
                .min(NODE_ORDER).orElse(null);
        if (absentTarget != null) {
            return new RebalanceAction.EnsureReplica(absentTarget);
        }
        NodeId orphan = firstDifference(actual.hostedNodes(), target.nodes());
        if (orphan != null) {
            if (!actual.require(orphan).cleanupSafe()) {
                return new RebalanceAction.Wait(RebalanceAction.Wait.Reason.CLEANUP_BUSY,
                        orphan, -1, -1);
            }
            return new RebalanceAction.DestroyReplica(orphan);
        }
        throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP);
    }

    private RebalanceAction prepareTransition(RebalanceObservation actual, GroupPlacementTarget target,
                                               GroupMembershipConfig current, VoterTransition transition,
                                               ToLongFunction<NodeId> catchUpBarrier) {
        if (transition.incoming() != null) {
            RebalanceAction preparation = prepareLearner(actual, transition.incoming(), catchUpBarrier);
            if (preparation != null) {
                return preparation;
            }
        }
        if (actual.leader().equals(transition.source())) {
            return transferFrom(actual, target, current, transition.source());
        }
        return transition.command(target);
    }

    private RebalanceAction prepareLearner(RebalanceObservation actual, NodeId nodeId,
                                           ToLongFunction<NodeId> catchUpBarrier) {
        ReplicaObservation replica = actual.require(nodeId);
        if (!replica.available()) {
            throw new RebalanceFailure(RebalanceFailure.Reason.TARGET_UNAVAILABLE);
        }
        if (!replica.hosted()) {
            return new RebalanceAction.EnsureReplica(nodeId);
        }
        if (!actual.membership().configuration().learners().contains(nodeId)) {
            return new RebalanceAction.AddLearner(nodeId);
        }
        long barrier = catchUpBarrier.applyAsLong(nodeId);
        if (barrier < actual.membership().configurationLogIndex() || barrier > actual.commitIndex()) {
            throw new IllegalArgumentException("catch-up barrier is outside the committed configuration sample");
        }
        if (replica.matchIndex() < barrier) {
            return new RebalanceAction.Wait(RebalanceAction.Wait.Reason.CATCH_UP,
                    nodeId, barrier, replica.matchIndex());
        }
        return null;
    }

    private RebalanceAction transferFrom(RebalanceObservation actual,
                                         GroupPlacementTarget target,
                                         GroupMembershipConfig current, NodeId source) {
        NodeId candidate = current.voters().stream()
                .filter(target.voters()::contains)
                .filter(id -> !id.equals(source))
                .filter(id -> actual.require(id).available()
                        && actual.require(id).matchIndex() >= actual.commitIndex())
                .min(NODE_ORDER)
                .orElse(null);
        return candidate == null
                ? RebalanceAction.Wait.forReason(
                        RebalanceAction.Wait.Reason.TRANSFER_TARGET_UNAVAILABLE)
                : new RebalanceAction.TransferLeadership(source, candidate);
    }

    private static NodeId firstDifference(Set<NodeId> first, Set<NodeId> second) {
        return first.stream().filter(id -> !second.contains(id)).min(NODE_ORDER).orElse(null);
    }

    private static void validate(RebalanceObservation actual, GroupPlacementTarget target) {
        if (!actual.groupId().equals(target.groupId())) {
            throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_TARGET);
        }
        for (NodeId nodeId : target.nodes()) {
            if (!actual.require(nodeId).available()) {
                throw new RebalanceFailure(RebalanceFailure.Reason.TARGET_UNAVAILABLE);
            }
        }
        for (NodeId nodeId : actual.membership().configuration().participants()) {
            if (!actual.replicas().containsKey(nodeId)) {
                throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP);
            }
        }
    }
}
