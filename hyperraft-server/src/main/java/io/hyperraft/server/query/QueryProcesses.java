package io.hyperraft.server.query;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Per-Group admission credit remains held while an interrupted business
 * callback runs.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class QueryProcesses {
    private final int capacity;
    private final List<QueryProcess> pending = new ArrayList<>();

    boolean admit(Supplier<QueryProcess> factory) {
        if (pending.size() >= capacity) {
            return false;
        }
        pending.add(factory.get());
        return true;
    }

    void poll(
            ReplicaView replica,
            ApplyView state,
            long now,
            BiConsumer<QueryProcess, QueryResponse> respond) {
        for (var iterator = pending.iterator(); iterator.hasNext(); ) {
            QueryProcess process = iterator.next();
            QueryResponse outcome = process.poll(replica, state, now);
            if (outcome != null) {
                process.responded();
                respond.accept(process, outcome);
            }
            if (process.removable()) {
                iterator.remove();
            }
        }
    }

    void stop(BiConsumer<QueryProcess, QueryResponse> respond) {
        for (QueryProcess process : pending) {
            if (!process.hasResponded()) {
                process.responded();
                respond.accept(
                        process,
                        QueryResponse.failure(
                                process.request().requestId(), QueryStatus.SERVER_STOPPED, null));
            }
        }
        pending.clear();
    }

    int size() {
        return pending.size();
    }

    List<QueryProcessView> view(long now) {
        return pending.stream().map(process -> process.view(now)).toList();
    }
}
