package io.hyperraft.runtime.state;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BooleanSupplier;

/**
 * Bounded local correlation ledger. Entries never enter replicated state or snapshots.
 */
final class PendingApplyResults {
    private final Semaphore credits = new Semaphore(4096);
    private final ConcurrentHashMap<LogEntry, WriteApplication> bound = new ConcurrentHashMap<>();

    WriteApplication reserve(long deadline, BooleanSupplier eligible) {
        if (!credits.tryAcquire()) {
            throw new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE);
        }
        return new WriteApplication(this, deadline, eligible);
    }

    void bind(LogEntry entry, WriteApplication result) {
        if (bound.putIfAbsent(entry, result) != null) {
            throw new IllegalStateException("duplicate local write binding");
        }
    }

    WriteApplication find(LogEntry entry) {
        return bound.get(entry);
    }

    void release(LogEntry entry, WriteApplication result) {
        if (entry != null) {
            bound.remove(entry, result);
        }
        credits.release();
    }
}
