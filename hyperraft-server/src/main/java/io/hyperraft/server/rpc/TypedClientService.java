package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.query.QueryProcessView;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Lifecycle adapter for the typed RPC subsystem assembled above the transport
 * implementation.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class TypedClientService implements ClientService {
    private final AeronWriteServer transport;
    private final ClientRequestRouter router;
    private final WriteCompletionTracker writes;
    private final QueryCompletionTracker queries;

    @Override
    public void start(ExecutorService resources) {
        transport.start(
                router::write,
                router::query,
                () -> {
                    writes.tick();
                    queries.tick();
                },
                resources);
    }

    @Override
    public void close() {
        writes.stop();
        queries.stop();
        transport.close();
    }

    @Override
    public int pendingWrites(GroupId group) {
        return writes.pending(group);
    }

    @Override
    public int pendingReads(GroupId group) {
        return queries.pending(group);
    }

    @Override
    public List<QueryProcessView> processes(GroupId group) {
        return queries.processList(group);
    }
}
