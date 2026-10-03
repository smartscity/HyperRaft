package io.hyperraft.runtime.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.SnapshotCapture;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * One Group's at-most-one local capture, durable save, and subsequent compaction.
 */
final class SnapshotGroup {
    private final GroupId groupId;
    private final SnapshotStateMachine machine;
    private final SnapshotStorage store;
    private final LogStorage log;
    private CompletableFuture<SnapshotDescriptor> pending;

    SnapshotGroup(GroupId groupId, SnapshotStateMachine machine,
                  SnapshotStorage store, LogStorage log) {
        this.groupId = groupId;
        this.machine = machine;
        this.store = store;
        this.log = log;
    }

    synchronized CompletableFuture<SnapshotDescriptor> capture(
            ApplyCoordinator apply, ExecutorService io) {
        if (pending != null) {
            return CompletableFuture.failedFuture(new IllegalStateException("Snapshot capture busy"));
        }
        CompletableFuture<SnapshotDescriptor> result = new CompletableFuture<>();
        pending = result;
        apply.capture(groupId, machine).whenComplete((captured, failure) -> {
            if (failure != null) {
                finish(result, null, failure);
                return;
            }
            try {
                io.execute(() -> save(captured, result));
            } catch (RuntimeException rejected) {
                finish(result, captured.image(), rejected);
            }
        });
        return result;
    }

    private void save(SnapshotCapture captured, CompletableFuture<SnapshotDescriptor> result) {
        SnapshotImage image = captured.image();
        Throwable failure = null;
        SnapshotDescriptor descriptor = null;
        try {
            descriptor = store.save(captured.lastIncludedIndex(), captured.lastIncludedTerm(), image);
            log.compactPrefix(captured.lastIncludedIndex(), captured.lastIncludedTerm());
        } catch (Throwable cause) {
            failure = cause;
        }
        if (failure == null) {
            finish(result, image, null, descriptor);
        } else {
            finish(result, image, failure);
        }
    }

    private void finish(CompletableFuture<SnapshotDescriptor> result,
                        SnapshotImage image, Throwable failure) {
        finish(result, image, failure, null);
    }

    private void finish(CompletableFuture<SnapshotDescriptor> result,
                        SnapshotImage image, Throwable failure,
                        SnapshotDescriptor descriptor) {
        if (image != null) {
            try {
                image.close();
            } catch (IOException closeFailure) {
                if (failure == null) {
                    failure = closeFailure;
                } else {
                    failure.addSuppressed(closeFailure);
                }
            }
        }
        synchronized (this) {
            pending = null;
        }
        if (failure == null) {
            result.complete(descriptor);
        } else {
            result.completeExceptionally(failure);
        }
    }

    synchronized CompletableFuture<SnapshotDescriptor> pending() {
        return pending;
    }
}
