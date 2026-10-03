package io.hyperraft.core.protocol;

import io.hyperraft.core.identity.SnapshotId;
import java.util.Objects;

/**
 * Correlated follower progress or terminal result for one Snapshot chunk.
 */
public record InstallSnapshotResult(long term, SnapshotId snapshotId,
                                    long expectedOffset, long installedIndex,
                                    Status status) {
    public enum Status {
        CONTINUE,
        INSTALLED,
        RETRY,
        ALREADY_AHEAD,
        STALE,
        REJECTED
    }

    public InstallSnapshotResult {
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(status, "status");
        if (term < 0 || expectedOffset < 0 || installedIndex < 0
                || (status == Status.INSTALLED && installedIndex < 1)) {
            throw new IllegalArgumentException("invalid InstallSnapshot result");
        }
    }
}
