package io.hyperraft.client.routing;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import java.util.Set;

/**
 * Chooses a candidate only; retry and write-outcome rules remain with each
 * exchange.
 */
interface RoutingStrategy {
    NodeId select(GroupId group, Set<NodeId> attempted);
}
