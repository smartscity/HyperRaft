package io.hyperraft.runtime.state;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.concurrent.CompletableFuture;

/**
 * Freezes one Group's apply and local queries at a State stripe ordering point.
 */
final class SnapshotFreezeWork implements StateWork {
    private final ApplyGroup group;
    private final long snapshotIndex;
    private final CompletableFuture<Boolean> result = new CompletableFuture<>();

    SnapshotFreezeWork(ApplyGroup group, long snapshotIndex) {
        this.group = group;
        this.snapshotIndex = snapshotIndex;
    }

    CompletableFuture<Boolean> result() {
        return result;
    }

    @Override
    public void execute() {
        try {
            result.complete(group.beginInstall(snapshotIndex));
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
    }

    @Override
    public void discard() {
        result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
    }
}
