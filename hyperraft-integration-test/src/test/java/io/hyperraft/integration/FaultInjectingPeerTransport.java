package io.hyperraft.integration;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/** Decorates real Aeron peer delivery without changing production protocol behavior. */
final class FaultInjectingPeerTransport implements PeerTransport {
    private final NodeId local;
    private final PeerTransport delegate;
    private final FaultNetwork network;

    FaultInjectingPeerTransport(NodeId local, PeerTransport delegate, FaultNetwork network) {
        this.local = local;
        this.delegate = delegate;
        this.network = network;
    }

    @Override
    public void start(PeerInbound inbound, Executor executor) {
        delegate.start(message -> {
            if (network.partitioned(message.sourceNodeId(), local, message.groupId())) {
                return PeerAdmission.REJECTED;
            }
            return inbound.admit(message);
        }, executor);
    }

    @Override
    public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
        return network.send(delegate, target, message);
    }

    @Override
    public void close() {
        delegate.close();
    }
}
