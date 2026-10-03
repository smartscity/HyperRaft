package io.hyperraft.storage.snapshot;

import io.hyperraft.core.snapshot.SnapshotImage;
import java.util.Optional;

/**
 * Group-bound port for durable, validated, streaming Snapshot data.
 */
public interface SnapshotStorage {
    Optional<SnapshotDescriptor> latest();

    SnapshotDescriptor save(long lastIncludedIndex, long lastIncludedTerm, SnapshotImage image);

    SnapshotReader open(SnapshotDescriptor descriptor);

    /**
     * Opens and pins the currently published generation as one operation.
     */
    default SnapshotReader openLatest() {
        return open(latest().orElseThrow(
                () -> new SnapshotFailure(SnapshotFailure.Reason.CORRUPT_SNAPSHOT,
                        "no published Snapshot")));
    }

    IncomingSnapshot beginInstall(SnapshotDescriptor descriptor);
}
