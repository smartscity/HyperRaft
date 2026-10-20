package io.hyperraft.control.observation;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Retains one disposable, versioned state view per configured Group.
 *
 * <p>The enclosing read-model monitor serializes access. It uses the existing
 * observation worker; this cache owns no executor or mutation authority.
 */
final class ReplicaStateCache {
    private final Map<GroupId, GroupReplicaState> groups = new HashMap<>();

    GroupReplicaState read(GroupId id, Set<NodeId> fallback) {
        return groups.computeIfAbsent(id, ignored -> new GroupReplicaState(
                ReplicaStateObservation.unavailable(id), fallback));
    }

    void publish(ReplicaStateObservation sample, Set<NodeId> fallback) {
        GroupReplicaState old = groups.get(sample.groupId());
        groups.put(sample.groupId(), new GroupReplicaState(sample,
                old == null ? fallback : old.knownNodes(), old != null && old.membershipKnown()));
    }

    void clear() {
        groups.clear();
    }

    Map<NodeId, io.hyperraft.transport.rpc.AdminCapabilities> capabilities() {
        Map<NodeId, io.hyperraft.transport.rpc.AdminCapabilities> result = new HashMap<>();
        groups.values().forEach(group -> group.capabilities().forEach((node, value) ->
                result.merge(node, value, (first, next) -> first.equals(next) ? first
                        : new io.hyperraft.transport.rpc.AdminCapabilities(1, node.value(), Map.of()))));
        return Map.copyOf(result);
    }
}
