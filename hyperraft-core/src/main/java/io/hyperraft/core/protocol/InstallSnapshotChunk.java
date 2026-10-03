package io.hyperraft.core.protocol;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Objects;

/**
 * One bounded, ordered InstallSnapshot payload slice from a current Leader.
 */
public record InstallSnapshotChunk(long term, NodeId leaderId, Snapshot snapshot,
                                   long payloadLength, long offset,
                                   byte[] data, boolean done, GroupMembership membership) {
    public static final int MAX_DATA_BYTES = 32 * 1024;

    public InstallSnapshotChunk {
        Objects.requireNonNull(leaderId, "leaderId");
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(data, "data");
        if (term < snapshot.lastIncludedTerm() || payloadLength < 0
                || offset < 0 || offset > payloadLength
                || data.length > MAX_DATA_BYTES
                || data.length > payloadLength - offset
                || done != (offset + data.length == payloadLength)) {
            throw new IllegalArgumentException("invalid InstallSnapshot chunk");
        }
        if (membership != null
                && membership.configurationLogIndex() > snapshot.lastIncludedIndex()) {
            throw new IllegalArgumentException("Snapshot membership exceeds boundary");
        }
        data = data.clone();
    }

    /**
     * Reads a legacy transfer whose Snapshot predates membership metadata.
     */
    public InstallSnapshotChunk(long term, NodeId leaderId, Snapshot snapshot,
                                long payloadLength, long offset,
                                byte[] data, boolean done) {
        this(term, leaderId, snapshot, payloadLength, offset, data, done, null);
    }

    @Override
    public byte[] data() {
        return data.clone();
    }
}
