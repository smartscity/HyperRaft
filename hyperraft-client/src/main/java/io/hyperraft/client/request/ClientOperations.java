package io.hyperraft.client.request;

import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.WriteResponse;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.concurrent.CompletionStage;

/**
 * Request subsystem boundary; keeps exchange types and admission credits inside
 * this package.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ClientOperations {
    private final ClientWrites writes;
    private final ClientQueries queries;
    private final ClientRequests<WriteExchange<?>> pendingWrites;
    private final ClientRequests<QueryExchange<?>> pendingReads;

    public static ClientOperations create(
            ClusterId cluster,
            CommandCodec commands,
            QueryCodec queries,
            ClientRouter router,
            ClientChannel channel,
            int maxWrites,
            int maxReads) {
        return create(cluster, commands, queries, router, channel, maxWrites, maxReads,
                io.hyperraft.client.WriteRetryPolicy.BOOTSTRAP);
    }

    public static ClientOperations create(
            ClusterId cluster, CommandCodec commands, QueryCodec queries,
            ClientRouter router, ClientChannel channel, int maxWrites, int maxReads,
            io.hyperraft.client.WriteRetryPolicy retryPolicy) {
        return ClientOperationsAssembler.assemble(
                cluster, commands, queries, router, channel, maxWrites, maxReads, retryPolicy);
    }

    public <R> CompletionStage<R> execute(GroupId group, Command<R> command, Duration timeout) {
        return writes.execute(group, command, timeout);
    }

    public <R> CompletionStage<R> query(
            GroupId group, Query<R> query, ReadConsistency consistency, Duration timeout) {
        return queries.query(group, query, consistency, timeout);
    }

    public void response(WriteResponse response) {
        writes.response(response);
    }

    public void response(QueryResponse response) {
        queries.response(response);
    }

    public void expire(long now) {
        pendingWrites.expire(now);
        pendingReads.expire(now);
    }

    public void failAll() {
        pendingWrites.failAll();
        pendingReads.failAll();
    }

    public void quiesce() {
        pendingWrites.quiesce();
        pendingReads.quiesce();
    }

    public int inflight() {
        return pendingWrites.size() + pendingReads.size();
    }
}
