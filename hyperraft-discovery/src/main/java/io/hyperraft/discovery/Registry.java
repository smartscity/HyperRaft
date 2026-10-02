package io.hyperraft.discovery;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record Registry(
        Map<ClusterId, Set<NodeId>> clusterNodes,
        Map<NodeId, Node> nodes,
        Map<NodeId, String> transportProviders
) {
    public Registry {
        Objects.requireNonNull(clusterNodes, "clusterNodes");
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(transportProviders, "transportProviders");
        clusterNodes = clusterNodes.entrySet().stream().collect(
                java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey,
                        entry -> Set.copyOf(entry.getValue())));
        nodes = Map.copyOf(nodes);
        transportProviders = Map.copyOf(transportProviders);
        for (Set<NodeId> members : clusterNodes.values()) {
            if (!nodes.keySet().containsAll(members)) {
                throw new IllegalArgumentException("missing node topology");
            }
        }
        if (!transportProviders.keySet().containsAll(nodes.keySet())
                || transportProviders.values().stream().anyMatch(value -> value.isBlank())) {
            throw new IllegalArgumentException("missing transport provider");
        }
    }
}
