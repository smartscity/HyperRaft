package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;
import java.util.Comparator;

/**
 * Ranks eligible candidates against the fixed session quotas and live projected loads.
 *
 * <p>Floors and ceilings are soft preferences. A Learner assignment must reserve
 * future opportunities for a Node that still needs Voter slots.
 */
final class PlacementBalance {
    private final ProjectedNodeLoads loads;
    private final long voterFloor;
    private final long learnerFloor;
    private final long voterCeiling;
    private final long learnerCeiling;
    private final long totalCeiling;

    PlacementBalance(ProjectedNodeLoads loads, PlacementPolicy policy, int nodes, int groups) {
        this.loads = loads;
        long voters = loads.sum(PlacementRole.VOTER) + (long) groups * policy.voterCount();
        long learners = loads.sum(PlacementRole.LEARNER) + (long) groups * policy.learnerCount();
        voterFloor = voters / nodes;
        learnerFloor = learners / nodes;
        voterCeiling = Math.ceilDiv(voters, nodes);
        learnerCeiling = Math.ceilDiv(learners, nodes);
        totalCeiling = Math.ceilDiv(loads.totalSum() + (long) groups * policy.replicaCount(), nodes);
    }

    void assign(NodeId node, PlacementRole role) {
        loads.assign(node, role);
    }

    Rank rank(PlacementNode candidate, CurrentGroupPlacement current, PlacementRole role,
              int domainRank, long tie, int remainingGroups) {
        NodeId nodeId = candidate.nodeId();
        long roleLoad = loads.roleCount(nodeId, role);
        long totalLoad = loads.totalCount(nodeId);
        long roleCeiling = role == PlacementRole.VOTER ? voterCeiling : learnerCeiling;
        long roleFloor = role == PlacementRole.VOTER ? voterFloor : learnerFloor;
        long currentRole = role == PlacementRole.VOTER
                ? candidate.currentLoad().voters() : candidate.currentLoad().learners();
        boolean underloaded = currentRole < roleFloor && roleLoad < roleFloor;
        long opportunities = remainingGroups;
        if (role == PlacementRole.LEARNER) {
            long futureVoterNeed = Math.max(0, voterFloor - loads.roleCount(nodeId, PlacementRole.VOTER));
            opportunities = Math.max(0, opportunities - futureVoterNeed);
        }
        boolean urgent = roleFloor > roleLoad && roleFloor - roleLoad >= opportunities;
        return new Rank(domainRank, underloaded ? 0 : 1, urgent ? 0 : 1,
                roleLoad >= roleCeiling ? 1 : 0, totalLoad >= totalCeiling ? 1 : 0,
                role.retained(current, nodeId) ? 0 : 1, roleLoad, totalLoad, tie, nodeId.value());
    }

    /**
     * Lexicographic precedence keeps the unsigned affinity tie-break last before Node identity.
     */
    record Rank(int domain, int underloaded, int urgent, int roleOver, int totalOver,
                int movement, long roleLoad, long totalLoad, long affinity, String nodeId)
            implements Comparable<Rank> {
        private static final Comparator<Rank> ORDER = Comparator.comparingInt(Rank::domain)
                .thenComparingInt(Rank::underloaded)
                .thenComparingInt(Rank::urgent)
                .thenComparingInt(Rank::roleOver)
                .thenComparingInt(Rank::totalOver)
                .thenComparingInt(Rank::movement)
                .thenComparingLong(Rank::roleLoad)
                .thenComparingLong(Rank::totalLoad)
                .thenComparing((left, right) -> Long.compareUnsigned(left.affinity, right.affinity))
                .thenComparing(Rank::nodeId);

        @Override
        public int compareTo(Rank other) {
            return ORDER.compare(this, other);
        }
    }
}
