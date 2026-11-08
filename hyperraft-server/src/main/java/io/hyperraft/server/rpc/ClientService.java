package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.server.query.QueryProcessView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;

/**
 * Optional client subsystem. Assembly chooses either typed RPC or the stateless absent
 * implementation.
 */
public interface ClientService extends AutoCloseable {
    ClientService NONE = new ClientService() {};

    default void start(ExecutorService resources, ExecutorService administration) {}

    /**
     * Binds the assembled Server's control facade before RPC admission starts.
     */
    default void bindAdministration(
            Function<AdminRequest, CompletionStage<AdminResponse>> handler) {}

    @Override
    default void close() {}

    /**
     * Uses typed write admission and result delivery without client transport.
     */
    default java.util.concurrent.CompletableFuture<io.hyperraft.transport.rpc.WriteResponse> writeLocally(
            io.hyperraft.transport.rpc.WriteRequest request, long term, java.time.Duration timeout) {
        return java.util.concurrent.CompletableFuture.failedFuture(
                new IllegalStateException("typed writes unavailable"));
    }

    default int pendingWrites(GroupId group) {
        return 0;
    }

    default int pendingReads(GroupId group) {
        return 0;
    }

    default List<QueryProcessView> processes(GroupId group) {
        return List.of();
    }

    /**
     * Publishes a recovered typed Replica to client admission.
     */
    default void register(GroupId group, ReplicaRuntime replica, StateMachine machine) {}

    /**
     * Stops new Group admission and reports whether accepted work has drained.
     */
    default boolean beginUnhost(GroupId group) {
        return true;
    }

    /**
     * Withdraws a drained Group from client tracking.
     */
    default void unregister(GroupId group) {}
}
