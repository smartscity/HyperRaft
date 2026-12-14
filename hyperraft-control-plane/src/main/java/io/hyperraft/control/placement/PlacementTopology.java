package io.hyperraft.control.placement;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.topology.ThreeZonePolicy;
import io.hyperraft.core.topology.TopologyLocation;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Binds a deployment's physical inventory and per-Group rules into one immutable snapshot.
 *
 * <p>Control shares this object across preview and execution. Its revision and
 * content identify the placement policy even if an operator reuses a revision.
 * It has no authority to move a replica or to change voting eligibility.
 */
public final class PlacementTopology {
    public static final PlacementTopology NONE = new PlacementTopology();

    private final Map<NodeId, TopologyLocation> locations;
    private final Map<GroupId, ThreeZonePolicy> policies;
    private final Optional<String> fingerprint;

    private PlacementTopology() {
        locations = Map.of();
        policies = Map.of();
        fingerprint = Optional.empty();
    }

    /**
     * Requires a single consistent inventory, including an independent host for
     * every Node that might coexist during a temporary migration.
     */
    public PlacementTopology(String revision, Map<NodeId, TopologyLocation> locations,
                             Map<GroupId, ThreeZonePolicy> policies) {
        this.locations = Map.copyOf(locations);
        this.policies = Map.copyOf(policies);
        if (this.policies.isEmpty() || this.policies.size() > 10_000 || this.locations.size() > 10_000) {
            throw new IllegalArgumentException("invalid multi-center inventory size");
        }
        validateLocations();
        fingerprint = Optional.of(digest(CanonicalGovernanceEncoding.identity(revision)));
    }

    private void validateLocations() {
        var hosts = new HashSet<String>();
        var regions = new HashMap<String, Set<String>>();
        for (TopologyLocation location : locations.values()) {
            if (!hosts.add(location.host())) {
                throw new IllegalArgumentException("physical host reused in multi-center inventory");
            }
            regions.computeIfAbsent(location.region(), ignored -> new HashSet<>()).add(location.zone());
        }
        for (ThreeZonePolicy policy : policies.values()) {
            if (!locations.equals(policy.locations())
                    || !regions.getOrDefault(policy.region(), Set.of()).containsAll(policy.zones())) {
                throw new IllegalArgumentException("Group policy disagrees with physical inventory");
            }
        }
    }

    /**
     * Rejects partial inventory and references outside the configured Cluster at assembly.
     */
    public void validateInventory(Set<NodeId> nodes, Set<GroupId> groups, boolean complete) {
        validateNodes(nodes);
        if (!policies.isEmpty() && (!complete || !groups.containsAll(policies.keySet()))) {
            throw new IllegalArgumentException("multi-center protection requires matching complete inventory");
        }
    }

    /**
     * An unlisted Group retains the existing soft domain preferences.
     */
    public Optional<ThreeZonePolicy> policy(GroupId group) {
        return Optional.ofNullable(policies.get(group));
    }

    /**
     * Supplies a stable binding for saved plans. The legacy mode has no topology version.
     */
    public Optional<String> fingerprint() {
        return fingerprint;
    }

    /**
     * Uses a region-qualified label for inventory-wide diversity diagnostics.
     */
    String failureDomain(PlacementNode node) {
        var location = locations.get(node.nodeId());
        return location == null ? node.failureDomain() : location.region() + '\0' + location.zone();
    }

    void validateNodes(Set<NodeId> nodes) {
        if (!policies.isEmpty() && !locations.keySet().equals(nodes)) {
            throw new IllegalArgumentException("physical topology does not cover the Node inventory");
        }
    }

    private String digest(String revision) {
        var nodes = new HashMap<String, List<String>>();
        locations.forEach((id, location) -> nodes.put(id.value(),
                List.of(location.region(), location.zone(), location.host())));
        var groups = new HashMap<String, Object>();
        policies.forEach((id, policy) -> groups.put(id.value(),
                Map.of("region", policy.region(), "zones", policy.zones().stream().sorted().toList())));
        return CanonicalGovernanceEncoding.digest("hyperraft-three-zone-placement-v1",
                Map.of("revision", revision, "locations", nodes, "groups", groups));
    }
}
