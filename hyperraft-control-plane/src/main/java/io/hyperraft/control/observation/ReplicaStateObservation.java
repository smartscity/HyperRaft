package io.hyperraft.control.observation;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminCapabilities;
import java.util.Map;
import java.util.Set;

/**
 * A bounded, partial collection of owner-published Replica samples.
 *
 * <p>Each source includes its own age. Missing and unsupported responses are
 * distinct from hosted, successfully sampled Replicas.
 */
public record ReplicaStateObservation(GroupId groupId, Map<NodeId, AdminReplicaState> replies,
                                      Set<NodeId> unsupported, Set<NodeId> unhosted,
                                      Map<NodeId, AdminCapabilities> capabilities) {
    public ReplicaStateObservation {
        replies = Map.copyOf(replies);
        unsupported = Set.copyOf(unsupported);
        unhosted = Set.copyOf(unhosted);
        capabilities = Map.copyOf(capabilities);
        if (replies.size() > 256 || replies.entrySet().stream().anyMatch(entry ->
                !entry.getKey().value().equals(entry.getValue().nodeId())
                        || !groupId.value().equals(entry.getValue().groupId()))) {
            throw new IllegalArgumentException("Replica observation identity or size");
        }
    }

    public ReplicaStateObservation(GroupId groupId, Map<NodeId, AdminReplicaState> replies,
                                   Set<NodeId> unsupported, Set<NodeId> unhosted) {
        this(groupId, replies, unsupported, unhosted, Map.of());
    }

    public static ReplicaStateObservation unavailable(GroupId group) {
        return new ReplicaStateObservation(group, Map.of(), Set.of(), Set.of());
    }
}
