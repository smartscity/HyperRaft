package io.hyperraft.server;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.ExecutorService;

/**
 * Hosts peer ingress and the shared replica dispatcher; resolves Group routing before admission.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class PeerService implements AutoCloseable {
    private final ClusterId clusterId;
    private final HostedReplicas replicas;
    private final PeerTransport transport;

    void start(ExecutorService resources) {
        replicas.start(resources);
        transport.start(this::receive, resources);
        replicas.dispatch(resources);
    }

    private PeerAdmission receive(PeerMessage message) {
        if (!clusterId.equals(message.clusterId())) {
            return PeerAdmission.REJECTED;
        }
        var replica = replicas.find(message.groupId());
        return replica == null ? PeerAdmission.REJECTED : replica.onPeerMessage(message);
    }

    @Override
    public void close() {
        replicas.quiesce();
        transport.close();
    }

    /**
     * Awaits accepted Replica I/O off the protocol owner while resources remain live.
     * An exception is reported independently of whether storage is safe to close.
     */
    void finishShutdown() {
        replicas.stop();
    }

    /**
     * Returns true only after all accepted Replica I/O and install cleanup exited.
     * Cancelled or synchronously failed drain requests leave this false.
     */
    boolean storageDrained() {
        return replicas.storageDrained();
    }

    boolean running() {
        return replicas.running();
    }
}
