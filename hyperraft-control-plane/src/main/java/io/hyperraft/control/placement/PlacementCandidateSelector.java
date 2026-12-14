package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Selects one Group at a time within a planning session's balance envelope.
 *
 * <p>Physical eligibility and distinct voter zones are hard constraints.
 * Only eligible candidates compete on load, movement and deterministic ties.
 */
final class PlacementCandidateSelector {
    private final List<PlacementNode> eligible;
    private final PlacementBalance balance;
    private final StablePlacementAffinity affinity = new StablePlacementAffinity();

    PlacementCandidateSelector(List<PlacementNode> eligible, PlacementBalance balance) {
        this.eligible = eligible;
        this.balance = balance;
    }

    GroupPlacementTarget select(GroupPlacementRequest request, PlacementPolicy policy,
                                PlacementDomains policyDomains, int remainingGroups) {
        List<PlacementNode> candidates = eligible.stream()
                .filter(node -> request.constraints().allows(node.nodeId()))
                .filter(node -> policyDomains.allows(node))
                .toList();
        if (candidates.size() < policy.replicaCount()) {
            throw new PlacementFailure(PlacementFailure.Reason.UNSATISFIABLE_PLACEMENT,
                    request.groupId(), candidates.size());
        }
        var selection = new Selection(request, candidates, policyDomains, remainingGroups);
        var voters = selection.assign(PlacementRole.VOTER, policy.voterCount());
        var learners = selection.assign(PlacementRole.LEARNER, policy.learnerCount());
        return new GroupPlacementTarget(request.groupId(), voters, learners);
    }

    /**
     * Owns the per-Group occupancy and tie-breaks for exactly one selection.
     * Each assignment immediately consumes one slot in the session projection.
     */
    private final class Selection {
        private final GroupPlacementRequest request;
        private final List<PlacementNode> candidates;
        private final PlacementDomains policyDomains;
        private final int remainingGroups;
        private final Map<NodeId, Long> ties;
        private final Set<NodeId> selected = new HashSet<>();
        private final Set<String> domains = new HashSet<>();

        Selection(GroupPlacementRequest request, List<PlacementNode> candidates,
                  PlacementDomains policyDomains, int remainingGroups) {
            this.request = request;
            this.candidates = candidates;
            this.policyDomains = policyDomains;
            this.remainingGroups = remainingGroups;
            ties = affinity.forGroup(request.groupId(), candidates);
        }

        Set<NodeId> assign(PlacementRole role, int count) {
            var assigned = new HashSet<NodeId>();
            for (int slot = 0; slot < count; slot++) {
                var node = choose(role);
                selected.add(node.nodeId());
                assigned.add(node.nodeId());
                String domain = policyDomains.domain(node);
                if (domain != null) {
                    domains.add(domain);
                }
                balance.assign(node.nodeId(), role);
            }
            return assigned;
        }

        private PlacementNode choose(PlacementRole role) {
            PlacementNode best = null;
            PlacementBalance.Rank bestRank = null;
            for (PlacementNode candidate : candidates) {
                if (selected.contains(candidate.nodeId())) {
                    continue;
                }
                String domain = policyDomains.domain(candidate);
                boolean occupied = domains.contains(domain);
                if (occupied && !policyDomains.allowsRepeat(role)) {
                    continue;
                }
                int priority = domain == null ? 1 : occupied ? 2 : 0;
                var rank = balance.rank(candidate, request.current(), role, priority,
                        ties.get(candidate.nodeId()), remainingGroups);
                if (bestRank == null || rank.compareTo(bestRank) < 0) {
                    best = candidate;
                    bestRank = rank;
                }
            }
            if (best == null) {
                throw new PlacementFailure(PlacementFailure.Reason.INSUFFICIENT_VOTER_ZONES,
                        request.groupId(), candidates.size());
            }
            return best;
        }
    }
}
