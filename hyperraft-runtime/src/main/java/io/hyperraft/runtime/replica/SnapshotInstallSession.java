package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.storage.snapshot.IncomingSnapshot;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.observability.metric.SnapshotObservation.InstallMeasurement;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one follower's transfer, prepared image and ordered activation state.
 *
 * <p>The Replica owner advances phases. Its serialized storage task installs
 * the receiver and prepared image before publishing completion. Cleanup waits
 * for that task and any submitted State work; it never races with their use
 * of these resources.
 */
final class SnapshotInstallSession implements AutoCloseable {
    enum Phase {
        RECEIVING,
        FREEZING,
        PREPARING,
        RESTORING
    }

    private final SnapshotDescriptor descriptor;
    private final long leaderTerm;
    private final InstallMeasurement measurement;
    private Phase phase = Phase.RECEIVING;
    private IncomingSnapshot incoming;
    private PeerRequest<InstallSnapshotChunk> lastRequest;
    private CompletableFuture<?> operation;
    private SnapshotImage image;

    SnapshotInstallSession(SnapshotDescriptor descriptor, long leaderTerm,
                           InstallMeasurement measurement) {
        this.descriptor = descriptor;
        this.leaderTerm = leaderTerm;
        this.measurement = measurement;
    }

    SnapshotDescriptor descriptor() {
        return descriptor;
    }

    long leaderTerm() {
        return leaderTerm;
    }

    InstallMeasurement measurement() {
        return measurement;
    }

    Phase phase() {
        return phase;
    }

    IncomingSnapshot incoming() {
        return incoming;
    }

    void receiving(IncomingSnapshot receiver) {
        incoming = receiver;
    }

    void freezing(PeerRequest<InstallSnapshotChunk> request,
                  CompletableFuture<Boolean> future) {
        lastRequest = request;
        operation = future;
        phase = Phase.FREEZING;
    }

    void preparing() {
        operation = null;
        phase = Phase.PREPARING;
    }

    /**
     * Takes ownership on the storage worker before its completion callback.
     *
     * <p>Even shutdown before the owner callback must release this image.
     */
    void prepared(SnapshotImage prepared) {
        if (phase != Phase.PREPARING || image != null) {
            throw new IllegalStateException("Snapshot image preparation out of order");
        }
        image = Objects.requireNonNull(prepared, "prepared Snapshot image");
    }

    SnapshotImage image() {
        return image;
    }

    void restoring(CompletableFuture<Void> future) {
        if (phase != Phase.PREPARING || image == null) {
            throw new IllegalStateException("Snapshot restore without prepared image");
        }
        operation = future;
        phase = Phase.RESTORING;
    }

    PeerRequest<InstallSnapshotChunk> lastRequest() {
        return lastRequest;
    }

    CompletableFuture<?> operation() {
        return operation;
    }

    @Override
    public void close() {
        measurement.close();
        if (incoming != null) {
            incoming.close();
            incoming = null;
        }
        if (image != null) {
            try {
                image.close();
            } catch (IOException ignored) {
                // A failed image release cannot change an already durable Snapshot.
            }
            image = null;
        }
    }
}
