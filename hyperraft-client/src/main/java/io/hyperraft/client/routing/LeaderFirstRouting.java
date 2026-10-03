package io.hyperraft.client.routing;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import lombok.RequiredArgsConstructor;

import java.util.Set;

@RequiredArgsConstructor
final class LeaderFirstRouting implements RoutingStrategy {
    private final LeaderHints hints;
    private final RoutingStrategy fallback;

    @Override
    public NodeId select(GroupId group, Set<NodeId> attempted) {
        NodeId leader = hints.get(group);
        return leader != null && !attempted.contains(leader)
                ? leader
                : fallback.select(group, attempted);
    }
}
