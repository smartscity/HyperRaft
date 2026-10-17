package io.hyperraft.observability;

import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.NodeQueueObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ReadIndexObservation;
import io.hyperraft.observability.metric.StateQueryObservation;
import io.hyperraft.observability.metric.TransportObservation;

import java.util.Objects;

/**
 * Prebound observation boundary for one Server RPC subsystem.
 *
 * <p>Queue slots are created only while assembling an actual bounded owner.
 * The RPC factory need not know the node registry or queue family labels.
 */
public final class ClientRpcObservation {
    private final ClientObservation clients;
    private final StateQueryObservation stateQueries;
    private final ReadIndexObservation reads;
    private final TransportObservation transport;
    private final NodeQueueObservation queues;

    ClientRpcObservation(ClientObservation clients, StateQueryObservation stateQueries,
                         ReadIndexObservation reads, TransportObservation transport,
                         NodeQueueObservation queues) {
        this.clients = Objects.requireNonNull(clients, "clients");
        this.stateQueries = Objects.requireNonNull(stateQueries, "stateQueries");
        this.reads = Objects.requireNonNull(reads, "reads");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.queues = queues;
    }

    public static ClientRpcObservation disabled(ClientObservation clients,
                                                StateQueryObservation stateQueries) {
        return new ClientRpcObservation(clients, stateQueries,
                ReadIndexObservation.disabled(), TransportObservation.disabled(), null);
    }

    public ClientObservation clients() {
        return clients;
    }

    public StateQueryObservation stateQueries() {
        return stateQueries;
    }

    public ReadIndexObservation reads() {
        return reads;
    }

    public TransportObservation transport() {
        return transport;
    }

    public QueueSlot pendingWrites(int capacity) {
        return queues == null ? QueueSlot.DISABLED : queues.pendingWrites(capacity);
    }

    public QueueSlot pendingQueries(int capacity) {
        return queues == null ? QueueSlot.DISABLED : queues.pendingQueries(capacity);
    }

    public QueueSlot pendingAdmin(int capacity) {
        return queues == null ? QueueSlot.DISABLED : queues.pendingAdmin(capacity);
    }

    public QueueSlot rpcOutbound(int capacity) {
        return queues == null ? QueueSlot.DISABLED : queues.rpcOutbound(capacity);
    }
}
