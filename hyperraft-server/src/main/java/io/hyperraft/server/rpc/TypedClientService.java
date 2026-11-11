package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.query.QueryProcessView;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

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
    private final AdminRequestExecution administration;

    @Override
    public synchronized void start(ExecutorService resources,
                                   ExecutorService administrationWorkers) {
        administration.start(administrationWorkers);
        writes.start();
        transport.start(
                router::write,
                router::query,
                administration::receive,
                () -> {
                    queries.tick();
                },
                resources);
    }

    @Override
    public java.util.concurrent.CompletableFuture<io.hyperraft.transport.rpc.WriteResponse> writeLocally(
            io.hyperraft.transport.rpc.WriteRequest request, long term, java.time.Duration timeout) {
        return router.writeLocally(request, term, timeout);
    }

    @Override
    public synchronized void close() {
        administration.close();
        writes.stop();
        queries.stop();
        transport.close();
    }

    @Override
    public void bindAdministration(
            Function<AdminRequest, CompletionStage<AdminResponse>> handler) {
        administration.bind(handler);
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

    @Override
    public synchronized void register(GroupId group, ReplicaRuntime replica,
                                      StateMachine machine) {
        if (machine == null) {
            return;
        }
        writes.register(group, replica);
        try {
            queries.register(group, replica, machine);
            router.register(group, true);
        } catch (RuntimeException failure) {
            queries.unregister(group);
            writes.unregister(group);
            throw failure;
        }
    }

    @Override
    public synchronized boolean beginUnhost(GroupId group) {
        router.unhost(group);
        writes.unhost(group);
        return writes.pending(group) == 0 && queries.pending(group) == 0;
    }

    @Override
    public synchronized void unregister(GroupId group) {
        if (writes.pending(group) != 0 || queries.pending(group) != 0) {
            throw new IllegalStateException("Group client work still pending");
        }
        queries.unregister(group);
        writes.unregister(group);
    }
}
