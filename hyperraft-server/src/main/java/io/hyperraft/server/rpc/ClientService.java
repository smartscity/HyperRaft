package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.query.QueryProcessView;

import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Optional client subsystem. Assembly chooses either typed RPC or the stateless absent
 * implementation.
 */
public interface ClientService extends AutoCloseable {
    ClientService NONE = new ClientService() {};

    default void start(ExecutorService resources) {}

    @Override
    default void close() {}

    default int pendingWrites(GroupId group) {
        return 0;
    }

    default int pendingReads(GroupId group) {
        return 0;
    }

    default List<QueryProcessView> processes(GroupId group) {
        return List.of();
    }
}
