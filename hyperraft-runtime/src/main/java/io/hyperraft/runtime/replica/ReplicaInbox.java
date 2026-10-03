package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Owns bounded peer/append admission, fair draining, and terminal completion of accepted appends.
 */
final class ReplicaInbox {
    record Append(byte[] payload, CompletableFuture<LogEntry> result) {}

    private final ReplicaTopology topology;
    private final ArrayBlockingQueue<PeerMessage> messages;
    private final ArrayBlockingQueue<Append> appends = new ArrayBlockingQueue<>(4096);
    private boolean accepting;
    private boolean preferAppend;

    ReplicaInbox(ReplicaTopology topology) {
        this(topology, 4096);
    }

    ReplicaInbox(ReplicaTopology topology, int peerCapacity) {
        this.topology = Objects.requireNonNull(topology, "topology");
        this.messages = new ArrayBlockingQueue<>(peerCapacity);
    }

    synchronized void start() {
        accepting = true;
    }

    synchronized PeerAdmission receive(PeerMessage message) {
        if (!accepting) {
            return PeerAdmission.STOPPED;
        }
        if (!topology.accepts(message.clusterId(), message.groupId(), message.sourceNodeId())) {
            return PeerAdmission.REJECTED;
        }
        return messages.offer(message) ? PeerAdmission.ACCEPTED : PeerAdmission.BACKPRESSURED;
    }

    synchronized CompletableFuture<LogEntry> append(byte[] payload) {
        Objects.requireNonNull(payload, "payload");
        CompletableFuture<LogEntry> result = new CompletableFuture<>();
        if (payload.length > 32 * 1024) {
            result.completeExceptionally(
                    new IllegalArgumentException("LogEntry payload too large"));
        } else if (!accepting) {
            result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
        } else if (!appends.offer(new Append(payload.clone(), result))) {
            result.completeExceptionally(new RuntimeFailure(Reason.BACKPRESSURE));
        }
        return result;
    }

    boolean drain(Consumer<PeerMessage> peerHandler, Consumer<Append> appendHandler) {
        if (preferAppend && drainAppend(appendHandler)) {
            return true;
        }
        PeerMessage message = messages.poll();
        if (message != null) {
            preferAppend = true;
            peerHandler.accept(message);
            return true;
        }
        return drainAppend(appendHandler);
    }

    private boolean drainAppend(Consumer<Append> handler) {
        Append append = appends.poll();
        if (append == null) {
            return false;
        }
        preferAppend = false;
        handler.accept(append);
        return true;
    }

    synchronized void stop(Throwable cause) {
        accepting = false;
        messages.clear();
        Append append;
        while ((append = appends.poll()) != null) {
            append.result().completeExceptionally(cause);
        }
    }
}
