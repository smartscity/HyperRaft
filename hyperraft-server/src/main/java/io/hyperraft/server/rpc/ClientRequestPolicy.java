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
    private enum Route {
        UNTYPED,
        TYPED
    }

    private final ClusterId cluster;
    private final java.util.Map<GroupId, Route> routes = new ConcurrentHashMap<>();

    ClientRequestPolicy(ClusterId cluster, Set<GroupId> hosted, Set<GroupId> typed) {
        this.cluster = java.util.Objects.requireNonNull(cluster, "cluster");
        hosted.forEach(group -> routes.put(group, Route.UNTYPED));
        typed.forEach(group -> routes.put(group, Route.TYPED));
    }

    void register(GroupId groupId, boolean isTyped) {
        routes.put(groupId, isTyped ? Route.TYPED : Route.UNTYPED);
    }

    void unhost(GroupId groupId) {
        routes.remove(groupId);
    }

    WriteStatus write(ClusterId requestedCluster, GroupId group) {
        if (!cluster.equals(requestedCluster)) {
            return WriteStatus.INVALID_REQUEST;
        }
        Route route = routes.get(group);
        if (route == Route.TYPED) {
            return WriteStatus.SUCCESS;
        }
        return route != null ? WriteStatus.INVALID_REQUEST : WriteStatus.NOT_LEADER;
    }

    QueryStatus query(ClusterId requestedCluster) {
        return cluster.equals(requestedCluster) ? QueryStatus.SUCCESS : QueryStatus.INVALID_REQUEST;
    }
}
