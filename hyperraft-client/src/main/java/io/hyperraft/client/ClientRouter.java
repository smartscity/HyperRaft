package io.hyperraft.client;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.Registry;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Group-local Leader hints over a fixed one-Cluster bootstrap topology. */
final class ClientRouter {
    private final Registry registry;
    private final List<NodeId> bootstrap;
    private final Set<NodeId> eligible;
    private final int maxCachedGroups;
    private final Map<GroupId, NodeId> leaders = new ConcurrentHashMap<>();

    ClientRouter(Registry registry, List<NodeId> bootstrap, Set<NodeId> eligible,
                 int maxCachedGroups) {
        this.registry = registry;
        this.bootstrap = List.copyOf(bootstrap);
        this.eligible = Set.copyOf(eligible);
        this.maxCachedGroups = maxCachedGroups;
    }

    Selection next(GroupId groupId, Set<NodeId> attempted) {
        NodeId leader = leaders.get(groupId);
        if (leader != null && !attempted.contains(leader)) {
            return new Selection(leader, registry.nodes().get(leader).endpoint());
        }
        for (NodeId nodeId : bootstrap) {
            if (!attempted.contains(nodeId)) {
                return new Selection(nodeId, registry.nodes().get(nodeId).endpoint());
            }
        }
        return null;
    }

    Selection selectRead(GroupId groupId, ReadConsistency consistency,
                         Set<NodeId> attempted) {
        if (consistency == ReadConsistency.LINEARIZABLE) return next(groupId, attempted);
        for (NodeId nodeId : bootstrap) {
            if (!attempted.contains(nodeId)) {
                return new Selection(nodeId, registry.nodes().get(nodeId).endpoint());
            }
        }
        return null;
    }

    void hint(GroupId groupId, NodeId leader) {
        if (leader != null && eligible.contains(leader)
                && registry.nodes().containsKey(leader)) {
            if (!leaders.containsKey(groupId) && leaders.size() >= maxCachedGroups) {
                leaders.remove(leaders.keySet().iterator().next());
            }
            leaders.put(groupId, leader);
        } else {
            leaders.remove(groupId);
        }
    }

    NodeId leader(GroupId groupId) {
        return leaders.get(groupId);
    }

    List<NodeId> bootstrap() {
        return new ArrayList<>(bootstrap);
    }

    record Selection(NodeId nodeId, Endpoint endpoint) {
    }
}
