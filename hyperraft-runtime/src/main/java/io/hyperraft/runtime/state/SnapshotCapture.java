package io.hyperraft.runtime.state;

import io.hyperraft.core.snapshot.SnapshotImage;

/**
 * One complete State stripe capture and the exact applied Raft position.
 */
public record SnapshotCapture(long lastIncludedIndex, long lastIncludedTerm,
                              SnapshotImage image) {
    public SnapshotCapture {
        if (lastIncludedIndex < 1 || lastIncludedTerm < 0 || image == null) {
            throw new IllegalArgumentException("invalid Snapshot capture");
        }
    }
}
