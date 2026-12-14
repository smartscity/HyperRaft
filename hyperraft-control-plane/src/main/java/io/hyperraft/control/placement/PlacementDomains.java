package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.topology.ThreeZonePolicy;

/**
 * Separates best-effort labels from hard eligibility and anti-affinity.
 * The selector resolves one strategy per Group before ranking any candidate.
 */
sealed interface PlacementDomains {
    static PlacementDomains forGroup(PlacementTopology topology, GroupId group) {
        return topology.policy(group).<PlacementDomains>map(Protected::new).orElse(Preferred.INSTANCE);
    }

    boolean allows(PlacementNode node);

    String domain(PlacementNode node);

    boolean allowsRepeat(PlacementRole role);

    /**
     * Caller-provided labels only influence rank. Unknown labels remain eligible.
     */
    enum Preferred implements PlacementDomains {
        INSTANCE;

        @Override
        public boolean allows(PlacementNode node) {
            return true;
        }

        @Override
        public String domain(PlacementNode node) {
            return node.failureDomain();
        }

        @Override
        public boolean allowsRepeat(PlacementRole role) {
            return true;
        }
    }

    /**
     * The configured inventory owns the zone. A soft label cannot override it.
     */
    record Protected(ThreeZonePolicy policy) implements PlacementDomains {
        @Override
        public boolean allows(PlacementNode node) {
            return policy.allows(node.nodeId());
        }

        @Override
        public String domain(PlacementNode node) {
            return policy.locations().get(node.nodeId()).zone();
        }

        @Override
        public boolean allowsRepeat(PlacementRole role) {
            return role == PlacementRole.LEARNER;
        }
    }
}
