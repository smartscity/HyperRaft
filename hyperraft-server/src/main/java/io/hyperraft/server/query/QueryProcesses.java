package io.hyperraft.server.query;

import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.core.query.ReadConsistency;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Per-Group admission credit remains held while an interrupted business
 * callback runs.
 */
final class QueryProcesses implements AutoCloseable {
    private final int capacity;
    private final QueueSlot observation;
    private final ClientObservation clients;
    private final List<QueryProcess> pending = new ArrayList<>();

    QueryProcesses(int capacity) {
        this(capacity, QueueSlot.DISABLED);
    }

    QueryProcesses(int capacity, QueueSlot observation) {
        this(capacity, observation, ClientObservation.disabled());
    }

    QueryProcesses(int capacity, QueueSlot observation, ClientObservation clients) {
        this.capacity = capacity;
        this.observation = observation;
        this.clients = clients;
    }

    boolean admit(Supplier<QueryProcess> factory) {
        if (pending.size() >= capacity) {
            observation.rejected();
            return false;
        }
        QueryProcess process = factory.get();
        pending.add(process);
        observation.admitted();
        clients.inflightAccepted(operation(process));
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
                observation.drained();
                clients.inflightReleased(operation(process));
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
            clients.inflightReleased(operation(process));
        }
        observation.cleared(pending.size());
        pending.clear();
    }

    int size() {
        return pending.size();
    }

    List<QueryProcessView> view(long now) {
        return pending.stream().map(process -> process.view(now)).toList();
    }

    @Override
    public void close() {
        observation.close();
    }

    private static Operation operation(QueryProcess process) {
        return process.request().consistency() == ReadConsistency.LOCAL
                ? Operation.QUERY_LOCAL : Operation.QUERY_LINEARIZABLE;
    }
}
