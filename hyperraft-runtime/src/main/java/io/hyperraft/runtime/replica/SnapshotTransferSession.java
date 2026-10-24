package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotReader;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One Leader term's bounded, single-inflight transfer to one follower.
 *
 * <p>The storage worker transfers reader ownership before selection completes.
 * All later progress belongs to the Replica owner. Shutdown waits for accepted
 * storage work before closing the reader, including a late selection result.
 */
final class SnapshotTransferSession implements AutoCloseable {
    enum Phase {
        SELECTING,
        READY,
        READING,
        WAITING
    }

    private final NodeId peer;
    private final long term;
    private Phase phase = Phase.SELECTING;
    private SnapshotDescriptor descriptor;
    private SnapshotReader reader;
    private long offset;
    private InstallSnapshotChunk pending;
    private long requestId;
    private long deadline;
    private final AtomicReference<SendFailure> sendFailure = new AtomicReference<>();

    SnapshotTransferSession(NodeId peer, long term) {
        this.peer = peer;
        this.term = term;
    }

    NodeId peer() {
        return peer;
    }

    long term() {
        return term;
    }

    Phase phase() {
        return phase;
    }

    SnapshotDescriptor descriptor() {
        return descriptor;
    }

    SnapshotReader reader() {
        return reader;
    }

    long offset() {
        return offset;
    }

    InstallSnapshotChunk pending() {
        return pending;
    }

    long requestId() {
        return requestId;
    }

    boolean timedOut(long now) {
        return phase == Phase.WAITING && now >= deadline;
    }

    void sendFailed(long id, Throwable failure) {
        sendFailure.set(new SendFailure(id, failure));
    }

    boolean retryAfterFailure() {
        SendFailure failure = sendFailure.getAndSet(null);
        return phase == Phase.WAITING && failure != null && failure.id() == requestId;
    }

    /**
     * Owns the pinned reader as soon as selection returns on the storage worker.
     */
    void selected(SnapshotReader opened) {
        if (phase != Phase.SELECTING) {
            throw new IllegalStateException("Snapshot already selected");
        }
        reader = java.util.Objects.requireNonNull(opened, "Snapshot reader");
        descriptor = reader.descriptor();
        phase = Phase.READY;
    }

    void reading() {
        if (phase != Phase.READY) {
            throw new IllegalStateException("Snapshot reader not ready");
        }
        phase = Phase.READING;
    }

    void sending(InstallSnapshotChunk chunk, long id, long now, long timeout) {
        if (phase != Phase.READING && phase != Phase.WAITING) {
            throw new IllegalStateException("Snapshot chunk not ready");
        }
        pending = chunk;
        requestId = id;
        deadline = now + timeout;
        sendFailure.set(null);
        phase = Phase.WAITING;
    }

    void acknowledge(long expectedOffset) {
        if (phase != Phase.WAITING || expectedOffset < 0
                || expectedOffset > descriptor.payloadLength()) {
            throw new IllegalArgumentException("invalid Snapshot transfer progress");
        }
        offset = expectedOffset;
        pending = null;
        phase = Phase.READY;
    }

    @Override
    public void close() {
        if (reader != null) {
            try {
                reader.close();
            } catch (IOException ignored) {
                // The caller will open a validated generation on retry.
            }
            reader = null;
        }
    }

    private record SendFailure(long id, Throwable cause) {}
}
