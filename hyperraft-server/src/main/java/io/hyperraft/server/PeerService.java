package io.hyperraft.server;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.concurrent.ExecutorService;

/** Hosts peer ingress and the shared replica dispatcher; resolves Group routing before admission. */
final class PeerService implements AutoCloseable {
    private final ClusterId clusterId;
    private final HostedReplicas replicas;
    private final PeerTransport transport;
    PeerService(ClusterId clusterId, HostedReplicas replicas, PeerTransport transport) {
        this.clusterId = clusterId;
        this.replicas = replicas;
        this.transport = transport;
    }

    void start(ExecutorService resources) {
        replicas.start(resources);
        transport.start(this::receive, resources);
        replicas.dispatch(resources);
    }

    private void receive(PeerMessage message) {
        if (!clusterId.equals(message.clusterId())) {
            return;
        }
        var replica = replicas.find(message.groupId());
        if (replica != null) {
            replica.onPeerMessage(message);
        }
    }

    @Override
    public void close() {
        replicas.quiesce();
        transport.close();
    }

    void finishShutdown() {
        replicas.stop();
    }

    boolean running() {
        return replicas.running();
    }

}
