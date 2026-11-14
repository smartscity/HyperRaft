package io.hyperraft.server;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.concurrent.ExecutorService;

/**
 * Hosts peer ingress and the shared replica dispatcher; resolves Group routing before admission.
 */
final class PeerService implements AutoCloseable {
    private final ClusterId clusterId;
    private final HostedReplicas replicas;
    private final PeerExecution execution;

    PeerService(ClusterId clusterId, HostedReplicas replicas, PeerTransport transport) {
        this.clusterId = clusterId;
        this.replicas = replicas;
        execution = PeerExecution.create(transport, replicas.dispatcher(), replicas::beginRetirement);
    }

    void start(ExecutorService resources) {
        try {
            replicas.start(resources);
            execution.start(this::receive, resources);
        } catch (RuntimeException | Error failure) {
            try {
                replicas.beginRetirement();
            } catch (RuntimeException | Error cleanup) {
                if (failure != cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    private PeerAdmission receive(PeerMessage message) {
        if (!execution.running()) {
            return PeerAdmission.STOPPED;
        }
        if (!clusterId.equals(message.clusterId())) {
            return PeerAdmission.REJECTED;
        }
        var replica = replicas.find(message.groupId());
        return replica == null ? PeerAdmission.REJECTED : replica.onPeerMessage(message);
    }

    boolean onOwnerThread() {
        return execution.onOwnerThread();
    }

    /**
     * Stops admission and initiates retirement without joining the active owner.
     */
    void requestOwnerStop() {
        execution.close();
        replicas.beginRetirement();
    }

    @Override
    public void close() {
        execution.close();
    }

    /**
     * Awaits accepted Replica I/O off the protocol owner while resources remain live.
     * An exception is reported independently of whether storage is safe to close.
     */
    void finishShutdown() {
        if (execution.onOwnerThread()) {
            replicas.beginRetirement();
            throw new IllegalStateException("Replica retirement must be awaited outside peer execution");
        }
        replicas.stop();
    }

    /**
     * Keeps execution-exit proof separate from accepted storage retirement.
     */
    boolean executionTerminated() {
        return execution.terminated();
    }

    /**
     * Returns true only after all accepted Replica I/O and install cleanup exited.
     * Cancelled or synchronously failed drain requests leave this false.
     */
    boolean storageDrained() {
        return replicas.storageDrained();
    }

    boolean running() {
        return execution.running() && replicas.running();
    }
}
