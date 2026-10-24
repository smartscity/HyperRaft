package io.hyperraft.runtime.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.SnapshotCapture;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotStorage;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;
import java.util.Optional;

/**
 * One local Replica's at-most-one capture, durable save, and subsequent compaction.
 */
final class SnapshotGroup {
    private final GroupId groupId;
    private final SnapshotStateMachine machine;
    private final SnapshotStorage store;
    private final LogStorage log;
    private final GroupMembership bootstrapMembership;
    private final BiConsumer<GroupMembership, Long> baseline;
    private CompletableFuture<SnapshotDescriptor> pending;

    SnapshotGroup(GroupId groupId, SnapshotStateMachine machine,
                  SnapshotStorage store, LogStorage log,
                  GroupMembership bootstrapMembership,
                  BiConsumer<GroupMembership, Long> baseline) {
        this.groupId = groupId;
        this.machine = machine;
        this.store = store;
        this.log = log;
        this.bootstrapMembership = bootstrapMembership;
        this.baseline = baseline;
    }

    synchronized Optional<SnapshotDescriptor> latest() {
        return store.latest();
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
            GroupMembership membership = snapshotMembership(captured.lastIncludedIndex());
            descriptor = store.save(captured.lastIncludedIndex(), captured.lastIncludedTerm(),
                    image, membership);
            if (baseline != null && membership != null) {
                baseline.accept(membership, captured.lastIncludedIndex());
            }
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

    private GroupMembership snapshotMembership(long snapshotIndex) {
        if (bootstrapMembership == null) {
            return null;
        }
        SnapshotDescriptor prior = store.latest().orElse(null);
        GroupMembership baseline = prior != null && prior.membership() != null
                ? prior.membership() : bootstrapMembership;
        long baselineIndex = prior == null ? log.boundaryIndex()
                : prior.snapshot().lastIncludedIndex();
        return new MembershipLog(log, baseline, baselineIndex).at(snapshotIndex);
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
