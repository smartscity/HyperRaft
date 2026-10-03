package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Defines which client requests this server may admit from its configured topology.
 *
 * <p>Hosted and typed Group admission changes only at the Server's Replica
 * lifecycle boundary. Query readiness remains with the Query tracker.
 */
final class ClientRequestPolicy {
    private final ClusterId cluster;
    private final Set<GroupId> hosted = ConcurrentHashMap.newKeySet();
    private final Set<GroupId> typed = ConcurrentHashMap.newKeySet();

    ClientRequestPolicy(ClusterId cluster, Set<GroupId> hosted, Set<GroupId> typed) {
        this.cluster = java.util.Objects.requireNonNull(cluster, "cluster");
        this.hosted.addAll(hosted);
        this.typed.addAll(typed);
    }

    void register(GroupId groupId, boolean isTyped) {
        hosted.add(groupId);
        if (isTyped) {
            typed.add(groupId);
        }
    }

    void unhost(GroupId groupId) {
        typed.remove(groupId);
        hosted.remove(groupId);
    }

    WriteStatus write(ClusterId requestedCluster, GroupId group) {
        if (!cluster.equals(requestedCluster)) {
            return WriteStatus.INVALID_REQUEST;
        }
        if (typed.contains(group)) {
            return WriteStatus.SUCCESS;
        }
        return hosted.contains(group) ? WriteStatus.INVALID_REQUEST : WriteStatus.NOT_LEADER;
    }

    QueryStatus query(ClusterId requestedCluster) {
        return cluster.equals(requestedCluster) ? QueryStatus.SUCCESS : QueryStatus.INVALID_REQUEST;
    }
}
