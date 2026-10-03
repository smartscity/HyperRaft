package io.hyperraft.runtime.state;

import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.concurrent.CompletableFuture;

/**
 * Captures a completed business state on its owning State stripe.
 */
final class SnapshotCaptureWork implements StateWork {
    private final ApplyGroup group;
    private final SnapshotStateMachine machine;
    private final CompletableFuture<SnapshotCapture> result = new CompletableFuture<>();

    SnapshotCaptureWork(ApplyGroup group, SnapshotStateMachine machine) {
        this.group = group;
        this.machine = machine;
    }

    CompletableFuture<SnapshotCapture> result() {
        return result;
    }

    @Override
    public void execute() {
        try {
            result.complete(group.capture(machine));
        } catch (Throwable failure) {
            result.completeExceptionally(failure);
        }
    }

    @Override
    public void discard() {
        result.completeExceptionally(new RuntimeFailure(Reason.SERVER_STOPPED));
    }
}
