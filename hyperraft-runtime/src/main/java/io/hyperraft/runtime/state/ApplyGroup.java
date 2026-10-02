package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.storage.log.LogStorage;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** Mutable apply state belongs to one Group and is advanced only on its stripe. */
final class ApplyGroup {
    final GroupId groupId;
    final LogStorage log;
    final CommittedEntryApplier applier;
    final int stripe;
    final AtomicBoolean pending = new AtomicBoolean();
    volatile long appliedIndex;
    volatile ApplyStatus status = ApplyStatus.RUNNING;
    volatile long failedIndex;
    volatile String failure;
    volatile long slowApplyCount;
    volatile long slowApplyIndex;
    volatile long slowApplyNanos;

    ApplyGroup(GroupId groupId, LogStorage log, CommittedEntryApplier applier,
               int stripe) {
        this.groupId = Objects.requireNonNull(groupId, "groupId");
        this.log = Objects.requireNonNull(log, "log");
        this.applier = Objects.requireNonNull(applier, "applier");
        this.stripe = stripe;
    }

    ApplyView view() {
        long applied = appliedIndex;
        long committed = log.commitIndex();
        long last = log.lastIndex();
        return new ApplyView(groupId, last, committed,
                applied, status, failedIndex, failure, pending.get(), stripe,
                slowApplyCount, slowApplyIndex, slowApplyNanos);
    }

    void fail(long index, String reason, Throwable cause) {
        failedIndex = index;
        failure = cause == null ? reason : reason + ": " + cause;
        status = ApplyStatus.APPLY_FAILED;
    }

    void stop() {
        pending.set(false);
        if (status == ApplyStatus.RUNNING) {
            status = ApplyStatus.STOPPED;
        }
    }

    void recordSlow(long index, long elapsedNanos) {
        slowApplyIndex = index;
        slowApplyNanos = elapsedNanos;
        slowApplyCount++;
    }
}
