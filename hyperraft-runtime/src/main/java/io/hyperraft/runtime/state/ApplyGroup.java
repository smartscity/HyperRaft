package io.hyperraft.runtime.state;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.storage.log.LogStorage;
import java.util.Objects;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;

/** Mutable apply state belongs to one Group and is advanced only on its stripe. */
final class ApplyGroup {
    private final GroupId groupId;
    private final LogStorage log;
    private final CommittedEntryApplier applier;
    private final int stripe;
    private volatile long appliedIndex;
    private volatile ApplyStatus status = ApplyStatus.RUNNING;
    private volatile long failedIndex;
    private volatile String failure;

    ApplyGroup(GroupId groupId, LogStorage log, CommittedEntryApplier applier,
            int stripe) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.log = Objects.requireNonNull(log, "log");
        this.applier = Objects.requireNonNull(applier, "applier");
        this.stripe = stripe;
    }

    GroupId groupId() {
        return groupId;
    }

    ApplyView view(boolean pending) {
        long applied = appliedIndex;
        long committed = log.commitIndex();
        long last = log.lastIndex();
        return new ApplyView(groupId, last, committed,
                applied, status, failedIndex, failure, pending, stripe);
    }

    void fail(long index, String reason, Throwable cause) {
        failedIndex = index;
        failure = cause == null ? reason : reason + ": " + cause;
        status = ApplyStatus.APPLY_FAILED;
    }

    void stop() {
        if (status == ApplyStatus.RUNNING) {
            status = ApplyStatus.STOPPED;
        }
    }

    void applyCommitted(BooleanSupplier accepting, int maxEntries) {
        int processed = 0;
        while (processed < maxEntries && accepting.getAsBoolean()
                && status == ApplyStatus.RUNNING) {
            long next = appliedIndex + 1;
            long committed;
            LogEntry entry;
            try {
                committed = log.commitIndex();
                if (next > committed) {
                    return;
                }
                entry = log.entry(next).orElse(null);
            } catch (Throwable cause) {
                fail(next, "APPLY_STORAGE_FAILURE", cause);
                return;
            }
            if (entry == null || entry.index() != next) {
                fail(next, "MISSING_COMMITTED_ENTRY", null);
                return;
            }
            if (entry.kind() == LogEntryKind.NO_OP) {
                appliedIndex = next;
                processed++;
                continue;
            }
            try {
                applier.apply(entry);
            } catch (Throwable cause) {
                fail(next, "APPLIER_FAILURE", cause);
                return;
            }
            appliedIndex = next;
            processed++;
        }
    }

    boolean hasCommittedWork() {
        return status == ApplyStatus.RUNNING && log.commitIndex() > appliedIndex;
    }

    void failExecutor(Throwable cause) {
        if (status == ApplyStatus.RUNNING) {
            fail(appliedIndex + 1, "STATE_EXECUTOR_FAILURE", cause);
        }
    }

    void requireQueryable() {
        if (status == ApplyStatus.STOPPED) {
            throw new RuntimeFailure(Reason.SERVER_STOPPED);
        }
        if (status == ApplyStatus.APPLY_FAILED) {
            throw new RuntimeFailure(Reason.APPLY_FAILED);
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
}
