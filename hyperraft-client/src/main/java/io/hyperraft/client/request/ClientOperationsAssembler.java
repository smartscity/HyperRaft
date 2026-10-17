package io.hyperraft.client.request;

import io.hyperraft.client.QueryFailure;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Builds bounded request lanes and their flows; owns no live exchange or
 * lifecycle state.
 */
final class ClientOperationsAssembler {
    private ClientOperationsAssembler() {}

    static ClientOperations assemble(
            ClusterId cluster,
            CommandCodec commands,
            QueryCodec queries,
            ClientRouter router,
            ClientChannel channel,
            int maxWrites,
            int maxReads, io.hyperraft.client.WriteRetryPolicy retryPolicy) {
        var ids = new AtomicLong();
        var pendingWrites =
                new ClientRequests<WriteExchange<?>>(
                        maxWrites,
                        ids::incrementAndGet,
                        () -> new WriteFailure(WriteStatus.SERVER_STOPPED),
                        () -> new WriteFailure(WriteStatus.BACKPRESSURE));
        var pendingReads =
                new ClientRequests<QueryExchange<?>>(
                        maxReads,
                        ids::incrementAndGet,
                        () -> new QueryFailure(QueryStatus.SERVER_STOPPED),
                        () -> new QueryFailure(QueryStatus.BACKPRESSURE));
        return new ClientOperations(
                new ClientWrites(cluster, commands, router, channel, pendingWrites, retryPolicy),
                new ClientQueries(cluster, queries, router, channel, pendingReads),
                pendingWrites,
                pendingReads);
    }
}
