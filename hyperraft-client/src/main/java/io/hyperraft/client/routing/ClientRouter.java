package io.hyperraft.client.routing;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.Registry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Routes through explicit read/write policies over the fixed bootstrap
 * topology.
 */
public final class ClientRouter {
    private final Registry registry;
    private final List<NodeId> bootstrap;
    private final LeaderHints hints;
    private final RoutingStrategy writes;
    private final Map<ReadConsistency, RoutingStrategy> reads;

    public ClientRouter(
            Registry registry, List<NodeId> bootstrap, Set<NodeId> eligible, int maxCachedGroups) {
        this.registry = registry;
        this.bootstrap = List.copyOf(bootstrap);
        this.hints = new LeaderHints(eligible, maxCachedGroups);
        RoutingStrategy local = new BootstrapRouting(this.bootstrap);
        writes = new LeaderFirstRouting(hints, local);
        reads = Map.of(ReadConsistency.LINEARIZABLE, writes, ReadConsistency.LOCAL, local);
    }

    public Selection next(GroupId groupId, Set<NodeId> attempted) {
        return resolve(writes.select(groupId, attempted));
    }

    public Selection selectRead(
            GroupId groupId, ReadConsistency consistency, Set<NodeId> attempted) {
        return resolve(reads.get(consistency).select(groupId, attempted));
    }

    private Selection resolve(NodeId node) {
        return node == null ? null : new Selection(node, registry.nodes().get(node).endpoint());
    }

    public void hint(GroupId groupId, NodeId leader) {
        hints.update(
                groupId, leader != null && registry.nodes().containsKey(leader) ? leader : null);
    }

    public NodeId leader(GroupId groupId) {
        return hints.get(groupId);
    }

    public List<NodeId> bootstrap() {
        return new ArrayList<>(bootstrap);
    }

    public record Selection(NodeId nodeId, Endpoint endpoint) {}
}
