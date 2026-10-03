package io.hyperraft.client.request;

import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ClientQueries {
    private final ClusterId cluster;
    private final QueryCodec codec;
    private final ClientRouter router;
    private final ClientChannel channel;
    private final ClientRequests<QueryExchange<?>> requests;
    private final AtomicBoolean dropNextResponse = new AtomicBoolean();

    <R> CompletableFuture<R> query(
            GroupId group, Query<R> query, ReadConsistency consistency, Duration timeout) {
        Objects.requireNonNull(group, "groupId");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(consistency, "consistency");
        Objects.requireNonNull(timeout, "timeout");
        long deadline;
        try {
            deadline = RequestDeadline.after(timeout);
        } catch (IllegalArgumentException failure) {
            return CompletableFuture.failedFuture(failure);
        }
        return requests.submit(
                (id, release) -> {
                    byte[] payload = codec.encodeQuery(query);
                    if (payload == null || payload.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
                        throw new IllegalArgumentException("Query payload exceeds 32 KiB");
                    }
                    var request =
                            new QueryRequest(
                                    id,
                                    cluster,
                                    group,
                                    channel.replyEndpoint(),
                                    consistency,
                                    Math.max(1, deadline - System.nanoTime()),
                                    payload);
                    return new QueryExchange<>(
                            request, query, codec, deadline, router, channel, release);
                },
                exchange -> exchange);
    }

    void response(QueryResponse response) {
        if (dropNextResponse.compareAndSet(true, false)) {
            return;
        }
        QueryExchange<?> exchange = requests.find(response.requestId());
        if (exchange != null) {
            exchange.response(response);
        }
    }

    void dropNextResponse() {
        dropNextResponse.set(true);
    }
}
