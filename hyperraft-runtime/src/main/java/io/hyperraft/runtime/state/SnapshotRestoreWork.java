package io.hyperraft.runtime.state;

import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.concurrent.CompletableFuture;

/**
 * Restores one prepared Snapshot on the Group's serial State stripe.
 */
final class SnapshotRestoreWork implements StateWork {
    private final ApplyGroup group;
    private final SnapshotStateMachine machine;
    private final SnapshotImage image;
    private final long index;
    private final CompletableFuture<Void> result = new CompletableFuture<>();

    SnapshotRestoreWork(ApplyGroup group, SnapshotStateMachine machine,
                        SnapshotImage image, long index) {
        this.group = group;
        this.machine = machine;
        this.image = image;
        this.index = index;
    }

    CompletableFuture<Void> result() {
        return result;
    }

    @Override
    public void execute() {
        try {
            group.completeInstall(machine, image, index);
            result.complete(null);
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
    }

    @Override
    public void discard() {
        result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
    }
}
