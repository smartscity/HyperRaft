package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.topology.ThreeZonePolicy;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Pairs the departing and arriving Voters for a single membership change.
 *
 * <p>Only unprotected Groups may grow or shrink the Voter set, leaving one
 * side absent. A protected replacement must preserve coverage on both sides
 * of Joint consensus. This decision is valid only for the observed Stable
 * membership and never substitutes for the owner's promotion barrier.
 */
record VoterTransition(NodeId source, NodeId incoming) {
    private static final Comparator<NodeId> NODE_ORDER = Comparator.comparing(NodeId::value);

    VoterTransition {
        if (source == null && incoming == null) {
            throw new IllegalArgumentException("missing voter change");
        }
    }

    /**
     * Checks both endpoints even when the planned membership is already present.
     *
     * <p>Prefer retiring a non-Leader. In a protected Group each departing
     * Voter has exactly one eligible replacement in the fixed target, since
     * each endpoint has one Voter per selected zone.
     */
    static Optional<VoterTransition> next(GroupMembershipConfig current, GroupPlacementTarget target,
                                          NodeId leader, Optional<ThreeZonePolicy> policy) {
        policy.ifPresent(zones -> validate(zones, current, target));
        if (current.voters().equals(target.voters())) {
            return Optional.empty();
        }
        NodeId source = current.voters().stream()
                .filter(node -> !target.voters().contains(node))
                .min(Comparator.comparing((NodeId node) -> node.equals(leader)).thenComparing(NODE_ORDER))
                .orElse(null);
        var candidates = target.voters().stream().filter(node -> !current.voters().contains(node));
        if (policy.isPresent()) {
            var zones = policy.orElseThrow();
            NodeId incoming = candidates.filter(node -> coversAfterSwap(zones, current.voters(), source, node))
                    .min(NODE_ORDER)
                    .orElseThrow(() -> new RebalanceFailure(RebalanceFailure.Reason.INVALID_TARGET));
            return Optional.of(new VoterTransition(source, incoming));
        }
        return Optional.of(new VoterTransition(source, candidates.min(NODE_ORDER).orElse(null)));
    }

    /**
     * Emits the mutation only after the planner has checked staging and leadership.
     */
    RebalanceAction.Mutation command(GroupPlacementTarget target) {
        if (source == null) {
            return new RebalanceAction.AddVoter(incoming);
        }
        if (incoming == null) {
            return new RebalanceAction.RemoveVoter(source);
        }
        return new RebalanceAction.ReplaceVoter(source, incoming, target.learners().contains(source));
    }

    private static void validate(ThreeZonePolicy zones, GroupMembershipConfig current,
                                 GroupPlacementTarget target) {
        if (!zones.accepts(current.voters(), current.learners())) {
            throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP);
        }
        if (!zones.accepts(target.voters(), target.learners())) {
            throw new RebalanceFailure(RebalanceFailure.Reason.INVALID_TARGET);
        }
    }

    private static boolean coversAfterSwap(ThreeZonePolicy zones, Set<NodeId> voters,
                                           NodeId source, NodeId incoming) {
        var next = new HashSet<>(voters);
        next.remove(source);
        next.add(incoming);
        return zones.covers(next);
    }
}
