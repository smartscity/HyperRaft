package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

/** Server-dispatched execution order and lifecycle orchestration; never allocates a worker. */
final class ReplicaAgent {
    private final ReplicaLifecycle lifecycle;
    private final ReplicaInbox inbox;
    private final ReplicaStorage storage;
    private final ReplicaProtocol protocol;
    private final ReplicaReadFlow reads;
    private final ReplicaDiagnostics diagnostics;

    ReplicaAgent(ReplicaLifecycle lifecycle, ReplicaInbox inbox, ReplicaStorage storage,
            ReplicaProtocol protocol, ReplicaReadFlow reads, ReplicaDiagnostics diagnostics) {
        this.lifecycle = lifecycle;
        this.inbox = inbox;
        this.storage = storage;
        this.protocol = protocol;
        this.reads = reads;
        this.diagnostics = diagnostics;
    }

    synchronized void start(ExecutorService executor) {
        if (lifecycle.running()) {
            throw new IllegalStateException("replica already running");
        }
        protocol.start(storage.start(executor));
        lifecycle.start();
        inbox.start();
        diagnostics.run();
    }

    boolean step() {
        if (!lifecycle.running()) {
            return false;
        }
        boolean readProgress = false;
        try {
            long now = System.nanoTime();
            var progress = reads.step(now);
            readProgress = progress.worked();
            if (progress.admitted()) {
                return true;
            }
            if (storage.busy()) {
                return storage.complete() || readProgress;
            }
            if (protocol.tick(now)) {
                return true;
            }
            return inbox.drain(protocol::receive, protocol::append) || readProgress;
        } catch (Throwable cause) {
            fail(cause instanceof CompletionException && cause.getCause() != null
                    ? cause.getCause() : cause);
            return readProgress;
        }
    }

    private void fail(Throwable cause) {
        lifecycle.fail(cause);
        terminate(cause);
    }

    synchronized void stop() {
        lifecycle.stop();
        terminate(new RuntimeFailure(Reason.SERVER_STOPPED));
    }

    private void terminate(Throwable cause) {
        reads.requests().stop(cause);
        storage.stop(cause);
        protocol.stop();
        inbox.stop(cause);
        diagnostics.run();
    }

    void receive(PeerMessage message) {
        inbox.receive(message);
    }

    CompletableFuture<LogEntry> append(byte[] payload) {
        return inbox.append(payload);
    }

    CompletableFuture<Long> readIndex(long deadline) {
        return reads.requests().admit(deadline);
    }

    boolean running() {
        return lifecycle.running();
    }

    ReplicaView view() {
        return diagnostics.view();
    }

    ElectionState electionState() {
        return diagnostics.electionState();
    }

    ReplicationProgress progress(NodeId peer) {
        return protocol.progress(peer);
    }

    Optional<LogEntry> entry(long index) {
        return storage.log().entry(index);
    }
}
