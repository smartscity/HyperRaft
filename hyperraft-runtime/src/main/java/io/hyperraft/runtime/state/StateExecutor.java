package io.hyperraft.runtime.state;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import java.util.function.BooleanSupplier;
import java.util.concurrent.Callable;

/** Applies one Group's committed entries in index order on a shared stripe. */
final class StateExecutor {
    <R> R query(Callable<R> callback) throws Exception {
        return callback.call();
    }

    void applyCommitted(ApplyGroup group, BooleanSupplier accepting) {
        applyCommitted(group, accepting, Integer.MAX_VALUE, Long.MAX_VALUE);
    }

    void applyCommitted(ApplyGroup group, BooleanSupplier accepting,
                        int maxEntries, long slowThresholdNanos) {
        int processed = 0;
        while (processed < maxEntries && accepting.getAsBoolean()
                && group.status == ApplyStatus.RUNNING) {
            long next = group.appliedIndex + 1;
            long committed;
            LogEntry entry;
            try {
                committed = group.log.commitIndex();
                if (next > committed) {
                    return;
                }
                entry = group.log.entry(next).orElse(null);
            } catch (Throwable cause) {
                group.fail(next, "APPLY_STORAGE_FAILURE", cause);
                return;
            }
            if (entry == null || entry.index() != next) {
                group.fail(next, "MISSING_COMMITTED_ENTRY", null);
                return;
            }
            if (entry.kind() == LogEntryKind.NO_OP) {
                group.appliedIndex = next;
                processed++;
                continue;
            }
            long started = System.nanoTime();
            try {
                group.applier.apply(entry);
            } catch (Throwable cause) {
                group.fail(next, "APPLIER_FAILURE", cause);
                return;
            } finally {
                long elapsed = System.nanoTime() - started;
                if (elapsed >= slowThresholdNanos) {
                    group.recordSlow(next, elapsed);
                }
            }
            group.appliedIndex = next;
            processed++;
        }
    }
}
