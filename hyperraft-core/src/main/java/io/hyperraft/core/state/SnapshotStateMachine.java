package io.hyperraft.core.state;

import io.hyperraft.core.snapshot.SnapshotImage;
import java.io.IOException;
import java.io.InputStream;

/**
 * Optional business capability for consistent Snapshot capture and restore.
 *
 * <p>Runtime calls capture and restore on the Group's State stripe, ordered
 * with apply and query. It calls readSnapshot on a shared storage worker.
 * Capture must return an immutable image of the completed state at that exact
 * callback. Restore must replace business state atomically or throw; a failed
 * restore leaves the Group unavailable until a fresh recovery.
 */
public interface SnapshotStateMachine extends StateMachine {
    SnapshotImage capture();

    SnapshotImage readSnapshot(InputStream source) throws IOException;

    void restore(SnapshotImage image);
}
