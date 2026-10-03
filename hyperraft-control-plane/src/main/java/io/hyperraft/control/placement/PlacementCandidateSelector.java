package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Applies hard candidate restrictions and ranks eligible Nodes for one Group.
 *
 * <p>Voters are selected before Learners. Domain diversity, role and total
 * balance envelopes, valid existing roles, projected counts, and stable
 * affinity are evaluated in that order. Every assignment updates projected
 * counts before the next candidate is ranked.
 */
final class PlacementCandidateSelector {
    private record Rank(int domain, int underloaded, int urgent, int roleOver,
                        int totalOver, int movement,
                        long roleLoad, long totalLoad, long affinity,
                        String nodeId) implements Comparable<Rank> {
        @Override
        public int compareTo(Rank other) {
            int result = Integer.compare(domain, other.domain);
            if (result == 0) {
                result = Integer.compare(underloaded, other.underloaded);
            }
            if (result == 0) {
                result = Integer.compare(urgent, other.urgent);
            }
            if (result == 0) {
                result = Integer.compare(roleOver, other.roleOver);
            }
            if (result == 0) {
                result = Integer.compare(totalOver, other.totalOver);
            }
            if (result == 0) {
                result = Integer.compare(movement, other.movement);
            }
            if (result == 0) {
                result = Long.compare(roleLoad, other.roleLoad);
            }
            if (result == 0) {
                result = Long.compare(totalLoad, other.totalLoad);
            }
            if (result == 0) {
                result = Long.compareUnsigned(affinity, other.affinity);
            }
            return result == 0 ? nodeId.compareTo(other.nodeId) : result;
        }
    }

    private final List<PlacementNode> eligible;
    private final ProjectedNodeLoads loads;
    private final long voterCeiling;
    private final long learnerCeiling;
    private final long totalCeiling;
    private final long voterFloor;
    private final long learnerFloor;
    private final StablePlacementAffinity affinity;

    PlacementCandidateSelector(List<PlacementNode> eligible, ProjectedNodeLoads loads,
                               long voterFloor, long learnerFloor, long voterCeiling,
                               long learnerCeiling, long totalCeiling) {
        this.eligible = eligible;
        this.loads = loads;
        this.voterCeiling = voterCeiling;
        this.learnerCeiling = learnerCeiling;
        this.totalCeiling = totalCeiling;
        this.voterFloor = voterFloor;
        this.learnerFloor = learnerFloor;
        this.affinity = new StablePlacementAffinity();
    }

    GroupPlacementTarget select(GroupPlacementRequest request, PlacementPolicy policy,
                                int remainingGroups) {
        List<PlacementNode> candidates = eligible.stream()
                .filter(node -> request.constraints().allows(node.nodeId())).toList();
        if (candidates.size() < policy.replicaCount()) {
            throw new PlacementFailure(PlacementFailure.Reason.UNSATISFIABLE_PLACEMENT,
                    request.groupId(), candidates.size());
        }
        Map<NodeId, Long> ties = affinity.forGroup(request.groupId(), candidates);
        Set<NodeId> selected = new HashSet<>();
        Set<String> domains = new HashSet<>();
        Set<NodeId> voters = new HashSet<>();
        Set<NodeId> learners = new HashSet<>();
        for (int slot = 0; slot < policy.voterCount(); slot++) {
            voters.add(choose(candidates, request, PlacementRole.VOTER,
                    selected, domains, ties, remainingGroups));
        }
        for (int slot = 0; slot < policy.learnerCount(); slot++) {
            learners.add(choose(candidates, request, PlacementRole.LEARNER,
                    selected, domains, ties, remainingGroups));
        }
        return new GroupPlacementTarget(request.groupId(), voters, learners);
    }

    private NodeId choose(List<PlacementNode> candidates, GroupPlacementRequest request,
                          PlacementRole role, Set<NodeId> selected, Set<String> domains,
                          Map<NodeId, Long> ties, int remainingGroups) {
        PlacementNode best = null;
        Rank bestRank = null;
        for (PlacementNode candidate : candidates) {
            NodeId nodeId = candidate.nodeId();
            if (selected.contains(nodeId)) {
                continue;
            }
            Rank rank = rank(candidate, request, role, domains, ties.get(nodeId),
                    remainingGroups);
            if (bestRank == null || rank.compareTo(bestRank) < 0) {
                best = candidate;
                bestRank = rank;
            }
        }
        if (best == null) {
            throw new PlacementFailure(PlacementFailure.Reason.UNSATISFIABLE_PLACEMENT,
                    request.groupId(), candidates.size());
        }
        selected.add(best.nodeId());
        if (best.failureDomain() != null) {
            domains.add(best.failureDomain());
        }
        loads.assign(best.nodeId(), role);
        return best.nodeId();
    }

    private Rank rank(PlacementNode candidate, GroupPlacementRequest request,
                      PlacementRole role, Set<String> selectedDomains, long tie,
                      int remainingGroups) {
        NodeId nodeId = candidate.nodeId();
        String domain = candidate.failureDomain();
        int domainRank = domain == null ? 1 : selectedDomains.contains(domain) ? 2 : 0;
        long roleLoad = loads.roleCount(nodeId, role);
        long totalLoad = loads.totalCount(nodeId);
        long roleCeiling = role == PlacementRole.VOTER ? voterCeiling : learnerCeiling;
        long roleFloor = role == PlacementRole.VOTER ? voterFloor : learnerFloor;
        long currentRole = role == PlacementRole.VOTER
                ? candidate.currentLoad().voters() : candidate.currentLoad().learners();
        boolean underloaded = currentRole < roleFloor && roleLoad < roleFloor;
        long opportunities = remainingGroups;
        if (role == PlacementRole.LEARNER) {
            long futureVoterNeed = Math.max(0,
                    voterFloor - loads.roleCount(nodeId, PlacementRole.VOTER));
            opportunities = Math.max(0, opportunities - futureVoterNeed);
        }
        boolean urgent = roleFloor > roleLoad
                && roleFloor - roleLoad >= opportunities;
        return new Rank(domainRank, underloaded ? 0 : 1, urgent ? 0 : 1,
                roleLoad >= roleCeiling ? 1 : 0,
                totalLoad >= totalCeiling ? 1 : 0,
                role.retained(request.current(), nodeId) ? 0 : 1,
                roleLoad, totalLoad, tie, nodeId.value());
    }
}
