package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.Set;

/**
 * Validates the external request namespace and dispatches opaque payloads to their owning trackers.
 */
final class ClientRequestRouter {
    private final ClusterId cluster;
    private final Set<GroupId> hosted;
    private final Set<GroupId> typed;
    private final WriteCompletionTracker writes;
    private final QueryCompletionTracker queries;
    private final ClientResponses responses;

    ClientRequestRouter(
            ClusterId cluster,
            Set<GroupId> hosted,
            Set<GroupId> typed,
            WriteCompletionTracker writes,
            QueryCompletionTracker queries,
            ClientResponses responses) {
        this.cluster = cluster;
        this.hosted = Set.copyOf(hosted);
        this.typed = Set.copyOf(typed);
        this.writes = writes;
        this.queries = queries;
        this.responses = responses;
    }

    void write(WriteRequest request) {
        if (!cluster.equals(request.clusterId())) {
            rejectWrite(request, WriteStatus.INVALID_REQUEST);
            return;
        }
        if (!typed.contains(request.groupId())) {
            rejectWrite(
                    request,
                    hosted.contains(request.groupId())
                            ? WriteStatus.INVALID_REQUEST
                            : WriteStatus.NOT_LEADER);
            return;
        }
        writes.accept(request);
    }

    private void rejectWrite(WriteRequest request, WriteStatus status) {
        responses.write(
                request.replyEndpoint(), WriteResponse.failure(request.requestId(), status, null));
    }

    void query(QueryRequest request) {
        if (!cluster.equals(request.clusterId())) {
            responses.query(
                    request.replyEndpoint(),
                    QueryResponse.failure(request.requestId(), QueryStatus.INVALID_REQUEST, null));
        } else {
            queries.accept(request);
        }
    }
}
