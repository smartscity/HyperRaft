package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded owner of active Group operations and same-target deduplication.
 *
 * <p>All admission and release methods are synchronized. There is no pending
 * queue: excess Groups fail with explicit backpressure. Terminal operations
 * leave this map so retry or restart can reconcile the same target anew.
 */
final class ActiveRebalances {
    record Admission(GroupRebalanceOperation operation, boolean created) {}

    private final int capacity;
    private final int perNodeCapacity;
    private final Map<GroupId, GroupRebalanceOperation> active = new HashMap<>();
    private final Map<NodeId, Integer> nodePressure = new HashMap<>();
    private final Map<GroupId, RebalanceStatus> recent = new LinkedHashMap<>();
    private boolean closed;

    ActiveRebalances(int capacity, int perNodeCapacity) {
        this.capacity = capacity;
        this.perNodeCapacity = perNodeCapacity;
    }

    synchronized Admission admit(GroupPlacementTarget target) {
        if (closed) {
            throw new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED);
        }
        for (GroupRebalanceOperation completed : active.values().stream()
                .filter(GroupRebalanceOperation::finished).toList()) {
            release(completed);
        }
        GroupRebalanceOperation existing = active.get(target.groupId());
        if (existing != null) {
            if (!existing.target().equals(target)) {
                throw new RebalanceFailure(RebalanceFailure.Reason.TARGET_CHANGED);
            }
            return new Admission(existing, false);
        }
        if (active.size() >= capacity) {
            throw new RebalanceFailure(RebalanceFailure.Reason.BACKPRESSURE);
        }
        if (target.nodes().stream().anyMatch(node ->
                nodePressure.getOrDefault(node, 0) >= perNodeCapacity)) {
            throw new RebalanceFailure(RebalanceFailure.Reason.BACKPRESSURE);
        }
        GroupRebalanceOperation created = new GroupRebalanceOperation(target);
        active.put(target.groupId(), created);
        recent.remove(target.groupId());
        target.nodes().forEach(node -> nodePressure.merge(node, 1, Integer::sum));
        return new Admission(created, true);
    }

    synchronized void release(GroupRebalanceOperation operation) {
        if (active.remove(operation.target().groupId(), operation)) {
            operation.target().nodes().forEach(node -> nodePressure.computeIfPresent(node,
                    (id, count) -> count == 1 ? null : count - 1));
            recent.put(operation.target().groupId(), operation.status());
            if (recent.size() > capacity * 4) {
                recent.remove(recent.keySet().iterator().next());
            }
        }
    }

    synchronized Map<GroupId, RebalanceStatus> statuses() {
        Map<GroupId, RebalanceStatus> views = new HashMap<>(recent);
        active.forEach((id, operation) -> views.put(id, operation.status()));
        return Map.copyOf(views);
    }

    synchronized void close() {
        closed = true;
        active.values().forEach(operation -> operation.fail(
                new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED)));
        active.clear();
        nodePressure.clear();
    }
}
