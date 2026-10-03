package io.hyperraft.client;

import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Resolves and validates the client's immutable bootstrap candidates.
 *
 * <p>Discovery supplies addresses for initial contact. A candidate becomes a
 * leader routing hint only after the client receives a protocol response.
 */
record BootstrapTopology(Registry registry, List<NodeId> bootstrap, Set<NodeId> members) {
    static BootstrapTopology from(ClientConfiguration settings) {
        Registry registry = Objects.requireNonNull(settings.discovery(), "discovery").registry();
        Set<NodeId> members = registry.clusterNodes().get(settings.clusterId());
        if (members == null || members.isEmpty()) {
            throw new IllegalArgumentException("Cluster has no bootstrap Nodes");
        }
        List<NodeId> bootstrap =
                settings.bootstrapNodes() == null
                        ? members.stream().sorted((a, b) -> a.value().compareTo(b.value())).toList()
                        : List.copyOf(settings.bootstrapNodes());
        if (bootstrap.isEmpty() || !members.containsAll(bootstrap)) {
            throw new IllegalArgumentException("bootstrap Nodes must belong to Cluster");
        }
        for (NodeId nodeId : bootstrap) {
            if (!settings.transport()
                    .provider()
                    .equals(registry.transportProviders().get(nodeId))) {
                throw new IllegalArgumentException("bootstrap transport provider mismatch");
            }
        }
        return new BootstrapTopology(registry, List.copyOf(bootstrap), Set.copyOf(members));
    }

    ClientRouter router(int maxCachedGroups) {
        return new ClientRouter(registry, bootstrap, members, maxCachedGroups);
    }
}
