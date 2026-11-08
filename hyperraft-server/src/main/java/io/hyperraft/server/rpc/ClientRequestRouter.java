package io.hyperraft.server.rpc;

import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.observability.metric.ClientObservation.Result;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Routes admitted client requests to write or query completion tracking.
 *
 * <p>Namespace decisions belong to {@link ClientRequestPolicy}. Rejected
 * requests receive their protocol-specific outcome through {@link ClientResponses}.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ClientRequestRouter {
    private final ClientRequestPolicy policy;
    private final WriteCompletionTracker writes;
    private final QueryCompletionTracker queries;
    private final ClientResponses responses;
    private final ClientObservation observation;

    synchronized void write(WriteRequest request) {
        WriteStatus status = policy.write(request.clusterId(), request.groupId());
        if (status != WriteStatus.SUCCESS) {
            rejectWrite(request, status);
            return;
        }
        writes.accept(request);
    }

    synchronized java.util.concurrent.CompletableFuture<WriteResponse> writeLocally(
            WriteRequest request, long term, java.time.Duration timeout) {
        WriteStatus status = policy.write(request.clusterId(), request.groupId());
        if (status != WriteStatus.SUCCESS) {
            return java.util.concurrent.CompletableFuture.completedFuture(
                    WriteResponse.failure(request.requestId(), status, null));
        }
        return writes.submit(request, term, timeout);
    }

    private void rejectWrite(WriteRequest request, WriteStatus status) {
        observation.completed(Operation.WRITE, Result.FAILURE, 0);
        responses.write(
                request.replyEndpoint(), WriteResponse.failure(request.requestId(), status, null));
    }

    synchronized void query(QueryRequest request) {
        QueryStatus status = policy.query(request.clusterId());
        if (status != QueryStatus.SUCCESS) {
            observation.completed(request.consistency() == ReadConsistency.LOCAL
                    ? Operation.QUERY_LOCAL : Operation.QUERY_LINEARIZABLE,
                    Result.FAILURE, 0);
            responses.query(
                    request.replyEndpoint(),
                    QueryResponse.failure(request.requestId(), status, null));
        } else {
            queries.accept(request);
        }
    }

    /**
     * Publishes a Group route only after its trackers have been registered.
     */
    synchronized void register(io.hyperraft.core.identity.GroupId groupId, boolean typed) {
        policy.register(groupId, typed);
    }

    /**
     * Stops new Group admission before accepted work is drained.
     */
    synchronized void unhost(io.hyperraft.core.identity.GroupId groupId) {
        policy.unhost(groupId);
    }
}
