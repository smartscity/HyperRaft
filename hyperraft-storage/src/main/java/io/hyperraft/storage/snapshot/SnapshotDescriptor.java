package io.hyperraft.storage.snapshot;

import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Objects;

/**
 * Durable Snapshot position and the exact number of payload bytes.
 */
public record SnapshotDescriptor(Snapshot snapshot, long payloadLength,
                                 GroupMembership membership) {
    public SnapshotDescriptor {
        Objects.requireNonNull(snapshot, "snapshot");
        if (payloadLength < 0) {
            throw new IllegalArgumentException("negative snapshot length");
        }
        if (membership != null
                && membership.configurationLogIndex() > snapshot.lastIncludedIndex()) {
            throw new IllegalArgumentException("Snapshot membership is newer than its boundary");
        }
    }

    /**
     * Reads a legacy Snapshot whose manifest predates persisted membership.
     */
    public SnapshotDescriptor(Snapshot snapshot, long payloadLength) {
        this(snapshot, payloadLength, null);
    }
}
