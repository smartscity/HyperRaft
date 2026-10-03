package io.hyperraft.client.routing;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.Set;

@RequiredArgsConstructor
final class BootstrapRouting implements RoutingStrategy {
    private final List<NodeId> nodes;

    @Override
    public NodeId select(GroupId group, Set<NodeId> attempted) {
        return nodes.stream().filter(node -> !attempted.contains(node)).findFirst().orElse(null);
    }
}
