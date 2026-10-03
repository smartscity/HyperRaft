package io.hyperraft.client.routing;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Bounded Group-local hints; admission and eviction are one atomic operation.
 */
final class LeaderHints {
    private final Set<NodeId> eligible;
    private final int capacity;
    private final Map<GroupId, NodeId> leaders = new LinkedHashMap<>();

    LeaderHints(Set<NodeId> eligible, int capacity) {
        this.eligible = Set.copyOf(eligible);
        if (capacity < 1) {
            throw new IllegalArgumentException("leader hint capacity");
        }
        this.capacity = capacity;
    }

    synchronized NodeId get(GroupId group) {
        return leaders.get(group);
    }

    synchronized void update(GroupId group, NodeId leader) {
        if (leader == null || !eligible.contains(leader)) {
            leaders.remove(group);
            return;
        }
        if (!leaders.containsKey(group) && leaders.size() == capacity) {
            leaders.remove(leaders.keySet().iterator().next());
        }
        leaders.put(group, leader);
    }
}
