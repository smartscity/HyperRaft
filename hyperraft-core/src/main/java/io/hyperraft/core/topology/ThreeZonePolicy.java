package io.hyperraft.core.topology;

import io.hyperraft.core.identity.NodeId;
import java.util.Map;
import java.util.Set;

/**
 * Constrains a Group to three named zones in one region.
 *
 * <p>The location snapshot can be shared by every policy in an inventory.
 * Only data voters contribute to coverage. Callers assess each side of a
 * joint transition separately, never the union of both voter sets.
 */
public record ThreeZonePolicy(String region, Set<String> zones, Map<NodeId, TopologyLocation> locations) {
    public ThreeZonePolicy {
        TopologyLocation.requireLabel(region);
        zones = Set.copyOf(zones);
        zones.forEach(TopologyLocation::requireLabel);
        if (zones.size() != 3) {
            throw new IllegalArgumentException("exactly three zones required");
        }
        locations = Map.copyOf(locations);
    }

    /**
     * Tests physical eligibility independently of current availability and role.
     */
    public boolean allows(NodeId node) {
        TopologyLocation location = locations.get(node);
        return location != null && region.equals(location.region()) && zones.contains(location.zone());
    }

    /**
     * Validates a stable placement, including temporary catch-up Learners.
     * The number of Learners may change without changing the voting geometry.
     */
    public boolean accepts(Set<NodeId> voters, Set<NodeId> learners) {
        return covers(voters) && learners.stream().allMatch(this::allows);
    }

    /**
     * Requires one voter per zone on independent physical hosts. Losing any
     * one of these zones leaves two configured votes out of three.
     */
    public boolean covers(Set<NodeId> voters) {
        return voters.size() == zones.size() && voters.stream().allMatch(this::allows)
                && voters.stream().map(locations::get).map(TopologyLocation::zone).distinct().count() == zones.size()
                && voters.stream().map(locations::get).map(TopologyLocation::host).distinct().count() == zones.size();
    }
}
