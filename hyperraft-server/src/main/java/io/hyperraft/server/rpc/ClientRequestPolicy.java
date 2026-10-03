package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.Set;

/**
 * Defines which client requests this server may admit from its configured topology.
 *
 * <p>Hosted and typed groups are immutable snapshots. Query group readiness is
 * evaluated by the query tracker, which also owns query-specific failure outcomes.
 */
record ClientRequestPolicy(ClusterId cluster, Set<GroupId> hosted, Set<GroupId> typed) {
    ClientRequestPolicy {
        hosted = Set.copyOf(hosted);
        typed = Set.copyOf(typed);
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
