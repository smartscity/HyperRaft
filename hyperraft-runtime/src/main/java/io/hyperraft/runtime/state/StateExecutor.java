package io.hyperraft.runtime.state;

import io.hyperraft.core.log.LogEntry;
import java.util.function.BooleanSupplier;

/** Applies one Group's committed entries in index order on a shared stripe. */
final class StateExecutor {
    void applyCommitted(ApplyGroup group, BooleanSupplier accepting) {
        while (accepting.getAsBoolean() && group.status == ApplyStatus.RUNNING) {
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
            try {
                group.applier.apply(entry);
            } catch (Throwable cause) {
                group.fail(next, "APPLIER_FAILURE", cause);
                return;
            }
            group.appliedIndex = next;
        }
    }
}
