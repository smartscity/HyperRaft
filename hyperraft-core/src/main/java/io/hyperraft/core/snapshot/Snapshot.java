package io.hyperraft.core.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.SnapshotId;
import java.util.Objects;

/**
 * Immutable Raft position represented by one complete applied business state.
 */
public record Snapshot(SnapshotId snapshotId, GroupId groupId,
                       long lastIncludedIndex, long lastIncludedTerm) {
    public Snapshot {
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(groupId, "groupId");
        if (lastIncludedIndex < 1 || lastIncludedTerm < 0) {
            throw new IllegalArgumentException("invalid snapshot position");
        }
    }
}
