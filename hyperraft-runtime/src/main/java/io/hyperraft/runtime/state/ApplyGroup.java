package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.observability.metric.StateObservation;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

/**
 * Mutable apply state belongs to one Group and is advanced only on its stripe.
 */
final class ApplyGroup {
    private final PendingApplyResults results = new PendingApplyResults();
    private final ApplyProgressPublication progress = new ApplyProgressPublication();
    private final GroupId groupId;
    private final LogStorage log;
    private final CommittedEntryApplier applier;
    private final StateObservation observation;
    private final int stripe;
    private volatile long appliedIndex;
    private volatile ApplyStatus status = ApplyStatus.RUNNING;
    private volatile long failedIndex;
    private volatile String failure;

    ApplyGroup(GroupId groupId, LogStorage log, CommittedEntryApplier applier, int stripe) {
        this(groupId, log, applier, stripe, StateObservation.disabled());
    }

    ApplyGroup(GroupId groupId, LogStorage log, CommittedEntryApplier applier,
               int stripe, StateObservation observation) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.log = Objects.requireNonNull(log, "log");
        this.applier = Objects.requireNonNull(applier, "applier");
        this.observation = Objects.requireNonNull(observation, "observation");
        this.stripe = stripe;
    }

    WriteApplication reserveWrite(long deadline, BooleanSupplier eligible) {
        return results.reserve(deadline, eligible);
    }

    void invalidateWrites() {
        results.invalidate();
    }

    GroupId groupId() {
        return groupId;
    }

    /**
     * Installs the position reached by startup replay before this Group is scheduled.
     */
    void restore(long replayedIndex) {
        if (appliedIndex != 0 || replayedIndex < 0 || replayedIndex != log.commitIndex()) {
            throw new IllegalArgumentException("invalid replayed apply position");
        }
        appliedIndex = replayedIndex;
        progress.publish(appliedIndex, status);
    }

    CommittedEntryApplier applier() {
        return applier;
    }

    SnapshotCapture capture(SnapshotStateMachine machine) {
        if (status != ApplyStatus.RUNNING || appliedIndex < 1
                || appliedIndex > log.commitIndex()) {
            throw new IllegalStateException("no complete applied state to capture");
        }
        long term = log.term(appliedIndex);
        if (term < 0) {
            throw new IllegalStateException("missing Snapshot boundary term");
        }
        SnapshotImage image = Objects.requireNonNull(machine.capture(), "Snapshot image");
        return new SnapshotCapture(appliedIndex, term, image);
    }

    boolean beginInstall(long snapshotIndex) {
        if (status != ApplyStatus.RUNNING) {
            throw new IllegalStateException("Group cannot begin Snapshot install");
        }
        if (snapshotIndex <= appliedIndex) {
            return false;
        }
        status = ApplyStatus.INSTALLING;
        progress.publish(appliedIndex, status);
        return true;
    }

    void completeInstall(SnapshotStateMachine machine, SnapshotImage image, long index) {
        if (status != ApplyStatus.INSTALLING || index <= appliedIndex
                || index > log.commitIndex()) {
            throw new IllegalStateException("invalid Snapshot activation position");
        }
        try {
            machine.restore(image);
            appliedIndex = index;
            status = ApplyStatus.RUNNING;
            progress.publish(appliedIndex, status);
        } catch (Throwable failure) {
            fail(index, Failure.SNAPSHOT_RESTORE_FAILURE, failure);
            throw new IllegalStateException("Snapshot restore failed", failure);
        }
    }

    void failInstall(Throwable failure) {
        if (status == ApplyStatus.INSTALLING) {
            fail(appliedIndex + 1, Failure.SNAPSHOT_RESTORE_FAILURE, failure);
        }
    }

    ApplyView view(boolean pending) {
        long applied = appliedIndex;
        long committed = log.commitIndex();
        long last = log.lastIndex();
        return new ApplyView(
                groupId, last, committed, applied, status, failedIndex, failure, pending, stripe);
    }

    io.hyperraft.transport.rpc.AdminReplicaState.Apply progress() {
        return progress.sample();
    }

    void sampleProgress() {
        progress.publish(appliedIndex, status);
    }

    private void fail(long index, Failure reason, Throwable cause) {
        failedIndex = index;
        failure = cause == null ? reason.name() : reason + ": " + cause;
        status = ApplyStatus.APPLY_FAILED;
        progress.publish(appliedIndex, status);
        results.invalidate();
    }

    void stop() {
        if (status == ApplyStatus.RUNNING || status == ApplyStatus.INSTALLING) {
            status = ApplyStatus.STOPPED;
            progress.publish(appliedIndex, status);
            results.invalidate();
        }
    }

    void applyCommitted(BooleanSupplier accepting, int maxEntries) {
        int processed = 0;
        java.util.List<LogEntry> completed = null;
        for (; processed < maxEntries && accepting.getAsBoolean()
                && status == ApplyStatus.RUNNING; processed++) {
            LogEntry entry = nextCommittedEntry();
            if (entry == null || !apply(entry)) {
                break;
            }
            appliedIndex = entry.index();
            WriteApplication result = results.find(entry);
            if (result != null) {
                try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                        "WRITE_APPLY_ENTRY_VISIBLE", "", groupId.value(), 0, entry.index())) {
                    // This local result's applied index is visible before batch-tail notification.
                }
                if (completed == null) {
                    completed = new java.util.ArrayList<>();
                }
                completed.add(entry);
            }
        }
        observation.batchApplied(processed);
        progress.publish(appliedIndex, status);
        if (completed != null) {
            for (LogEntry entry : completed) {
                try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                        "WRITE_RESULT_PUBLISHED", "", groupId.value(), 0, entry.index())) {
                    results.published(entry);
                }
            }
        }
    }

    private LogEntry nextCommittedEntry() {
        long next = appliedIndex + 1;
        try {
            if (next > log.commitIndex()) {
                return null;
            }
            LogEntry entry;
            try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                    "APPLY_READ", "", groupId.value(), 0, next)) {
                entry = log.entry(next).orElse(null);
            }
            if (entry == null || entry.index() != next) {
                fail(next, Failure.MISSING_COMMITTED_ENTRY, null);
                return null;
            }
            return entry;
        } catch (Throwable cause) {
            fail(next, Failure.APPLY_STORAGE_FAILURE, cause);
            return null;
        }
    }

    private boolean apply(LogEntry entry) {
        try {
            if (entry.kind() == LogEntryKind.DATA) {
                applier.apply(entry, results.find(entry));
            }
            return true;
        } catch (Throwable cause) {
            fail(entry.index(), Failure.APPLIER_FAILURE, cause);
            return false;
        }
    }

    boolean hasCommittedWork() {
        return status == ApplyStatus.RUNNING && log.commitIndex() > appliedIndex;
    }

    void failExecutor(Throwable cause) {
        if (status == ApplyStatus.RUNNING) {
            fail(appliedIndex + 1, Failure.STATE_EXECUTOR_FAILURE, cause);
        }
    }

    void requireQueryable() {
        if (status == ApplyStatus.STOPPED) {
            throw new RuntimeFailure(Reason.SERVER_STOPPED);
        }
        if (status == ApplyStatus.APPLY_FAILED) {
            throw new RuntimeFailure(Reason.APPLY_FAILED);
        }
        if (status == ApplyStatus.INSTALLING) {
            throw new RuntimeFailure(Reason.BACKPRESSURE);
        }
    }

    <R> R query(Callable<R> callback, long deadlineNanos) throws Exception {
        requireQueryable();
        checkDeadline(deadlineNanos);
        R result = callback.call();
        checkDeadline(deadlineNanos);
        return result;
    }

    private void checkDeadline(long deadlineNanos) {
        if (System.nanoTime() >= deadlineNanos) {
            throw new RuntimeFailure(Reason.TIMEOUT);
        }
    }

    private enum Failure {
        APPLY_STORAGE_FAILURE,
        MISSING_COMMITTED_ENTRY,
        APPLIER_FAILURE,
        STATE_EXECUTOR_FAILURE,
        SNAPSHOT_RESTORE_FAILURE
    }
}
