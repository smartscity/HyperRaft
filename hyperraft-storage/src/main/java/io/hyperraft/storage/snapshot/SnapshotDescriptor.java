package io.hyperraft.storage.snapshot;

import io.hyperraft.core.snapshot.Snapshot;
import java.util.Objects;

/**
 * Durable Snapshot position and the exact number of payload bytes.
 */
public record SnapshotDescriptor(Snapshot snapshot, long payloadLength) {
    public SnapshotDescriptor {
        Objects.requireNonNull(snapshot, "snapshot");
        if (payloadLength < 0) {
            throw new IllegalArgumentException("negative snapshot length");
        }
    }
}
