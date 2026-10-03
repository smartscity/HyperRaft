package io.hyperraft.client.request;

import io.hyperraft.client.QueryFailure;
import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;

import java.util.HashSet;
import java.util.Set;

/**
 * Owns one read's retry budget; its consistency and encoded payload remain
 * fixed.
 */
final class QueryExchange<R> extends ClientExchange<R> {
    private final QueryRequest request;
    private final Query<R> query;
    private final QueryCodec codec;
    private final ClientRouter router;
    private final ClientChannel channel;
    private final Set<NodeId> attempted = new HashSet<>();
    private NodeId lastTarget;
    private QueryStatus lastFailure = QueryStatus.NOT_LEADER;

    QueryExchange(
            QueryRequest request,
            Query<R> query,
            QueryCodec codec,
            long deadline,
            ClientRouter router,
            ClientChannel channel,
            Runnable release) {
        super(request.requestId(), deadline, release);
        this.request = request;
        this.query = query;
        this.codec = codec;
        this.router = router;
        this.channel = channel;
        result().whenComplete(
                        (ignored, failure) -> {
                            if (result().isCancelled()) {
                                cancel();
                            }
                        });
    }

    @Override
    synchronized void start() {
        if (done()) {
            return;
        }
        long now = System.nanoTime();
        if (now >= deadline()) {
            timedOut();
            return;
        }
        var selection = router.selectRead(request.groupId(), request.consistency(), attempted);
        if (selection == null) {
            fail(new QueryFailure(lastFailure));
            return;
        }
        attempted.add(selection.nodeId());
        lastTarget = selection.nodeId();
        QueryRequest attempt =
                new QueryRequest(
                        request.requestId(),
                        request.clusterId(),
                        request.groupId(),
                        request.replyEndpoint(),
                        request.consistency(),
                        Math.max(1, deadline() - now),
                        request.queryPayload());
        try {
            channel.send(selection.endpoint(), attempt, deadline())
                    .whenComplete(
                            (ignored, failure) -> {
                                if (failure != null) {
                                    start();
                                }
                            });
        } catch (RuntimeException failure) {
            start();
        }
    }

    synchronized void response(QueryResponse response) {
        if (done()) {
            return;
        }
        switch (response.status()) {
            case SUCCESS -> {
                if (response.leaderHint() != null) {
                    router.hint(request.groupId(), response.leaderHint());
                } else if (request.consistency() == ReadConsistency.LINEARIZABLE) {
                    router.hint(request.groupId(), lastTarget);
                }
                decode(response.resultPayload());
            }
            case NOT_LEADER, LEADERSHIP_CHANGED -> {
                lastFailure = response.status();
                router.hint(request.groupId(), response.leaderHint());
                start();
            }
            case UNKNOWN_GROUP -> {
                lastFailure = QueryStatus.UNKNOWN_GROUP;
                start();
            }
            default -> fail(new QueryFailure(response.status()));
        }
    }

    private void decode(byte[] payload) {
        try {
            succeed(codec.decodeResult(query, payload));
        } catch (RuntimeException failure) {
            fail(new QueryFailure(QueryStatus.RESULT_DECODE_FAILED, failure));
        }
    }

    @Override
    synchronized void timedOut() {
        fail(new QueryFailure(QueryStatus.TIMEOUT));
    }

    @Override
    synchronized void transportFailed() {
        fail(new QueryFailure(QueryStatus.SERVER_STOPPED));
    }
}
