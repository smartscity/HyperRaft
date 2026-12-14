package io.hyperraft.control.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.hyperraft.control.placement.PlacementTopology;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.topology.ThreeZonePolicy;
import io.hyperraft.core.topology.TopologyLocation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adapts a deployment's inventory and protected Groups to one immutable topology.
 *
 * <p>The bounded input retains its original order for JSON round trips. Each
 * Group shares the same compiled location map. No network or Raft observation
 * is inferred from the deployment's physical host labels.
 */
public final class MultiCenterConfig {
    @JsonProperty
    private final String revision;
    @JsonProperty
    private final List<Location> locations;
    @JsonProperty
    private final List<ProtectedGroup> groups;
    private final PlacementTopology topology;

    @JsonCreator
    public MultiCenterConfig(@JsonProperty("revision") String revision,
                             @JsonProperty("locations") List<Location> locations,
                             @JsonProperty("groups") List<ProtectedGroup> groups) {
        if (locations == null || locations.isEmpty() || locations.size() > 10_000
                || groups == null || groups.isEmpty() || groups.size() > 10_000) {
            throw new IllegalArgumentException("invalid multi-center inventory size");
        }
        this.revision = revision;
        this.locations = List.copyOf(locations);
        this.groups = List.copyOf(groups);
        var nodes = indexLocations(this.locations);
        var policies = new HashMap<GroupId, ThreeZonePolicy>();
        for (var group : this.groups) {
            var policy = new ThreeZonePolicy(group.region(), Set.copyOf(group.zones()), nodes);
            if (policies.putIfAbsent(new GroupId(group.groupId()), policy) != null) {
                throw new IllegalArgumentException("duplicate protected Group");
            }
        }
        topology = new PlacementTopology(revision, nodes, policies);
    }

    private static Map<NodeId, TopologyLocation> indexLocations(List<Location> locations) {
        var nodes = new HashMap<NodeId, TopologyLocation>();
        for (var location : locations) {
            var value = new TopologyLocation(location.region(), location.zone(), location.host());
            if (nodes.putIfAbsent(new NodeId(location.nodeId()), value) != null) {
                throw new IllegalArgumentException("duplicate Node location");
            }
        }
        return Map.copyOf(nodes);
    }

    /**
     * Returns the deployment snapshot shared by validation and governed planning.
     */
    public PlacementTopology topology() {
        return topology;
    }

    /**
     * One physical location keyed by the configured Node identity.
     */
    public record Location(String nodeId, String region, String zone, String host) {}

    /**
     * A Group explicitly enrolled in one region's three distinct zones.
     */
    public record ProtectedGroup(String groupId, String region, List<String> zones) {
        public ProtectedGroup {
            zones = List.copyOf(zones);
            if (zones.size() != 3) {
                throw new IllegalArgumentException("three zones required per protected Group");
            }
        }
    }
}
