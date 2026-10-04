package io.hyperraft.server.query;

import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.observability.metric.StateQueryObservation;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import io.hyperraft.transport.rpc.QueryStatus;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Adapts opaque RPC payloads to business Queries on the owning State stripe.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class QueryInvocation {
    private static final Logger LOG = Logger.getLogger(QueryCompletionTracker.class.getName());
    private final StateMachine machine;
    private final QueryCodec codec;
    private final long slowThresholdNanos;
    private final StateQueryObservation observation;

    byte[] execute(QueryRequest request, QueryExecution execution, long deadline) {
        checkDeadline(deadline);
        Query<?> query;
        try {
            query = codec.decodeQuery(request.queryPayload());
            execution.decoded(query.getClass());
        } catch (RuntimeException failure) {
            throw new QueryExecutionFailure(QueryStatus.INVALID_REQUEST, failure);
        }
        execution.checkCancelled();
        long started = System.nanoTime();
        Object value;
        try {
            value = machine.query(query);
        } catch (RuntimeException failure) {
            LOG.log(
                    Level.WARNING,
                    "Query failed groupId="
                            + request.groupId().value()
                            + " requestId="
                            + request.requestId()
                            + " queryType="
                            + execution.queryType(),
                    failure);
            throw new QueryExecutionFailure(QueryStatus.QUERY_FAILED, failure);
        } finally {
            long elapsed = System.nanoTime() - started;
            observation.executed(request.consistency(), elapsed,
                    elapsed >= slowThresholdNanos);
            if (elapsed >= slowThresholdNanos) {
                LOG.warning(
                        "Slow Query groupId="
                                + request.groupId().value()
                                + " requestId="
                                + request.requestId()
                                + " queryType="
                                + execution.queryType()
                                + " elapsedNanos="
                                + elapsed);
            }
        }
        checkDeadline(deadline);
        execution.encoding();
        try {
            byte[] encoded = codec.encodeResult(query, value);
            if (encoded == null || encoded.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
                throw new QueryExecutionFailure(QueryStatus.RESULT_TOO_LARGE, null);
            }
            return encoded;
        } catch (QueryExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new QueryExecutionFailure(QueryStatus.RESULT_ENCODE_FAILED, failure);
        }
    }

    private void checkDeadline(long deadline) {
        if (System.nanoTime() >= deadline) {
            throw new QueryExecutionFailure(QueryStatus.TIMEOUT, null);
        }
    }
}
