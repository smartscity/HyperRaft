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
    private final java.util.Set<WriteApplication> reserved = ConcurrentHashMap.newKeySet();
    private final Semaphore credits = new Semaphore(4096);
    private final ConcurrentHashMap<LogEntry, WriteApplication> bound = new ConcurrentHashMap<>();

    PendingApplyResults() {
        WriteApplication.initialize();
    }

    WriteApplication reserve(long deadline, BooleanSupplier eligible) {
        if (!credits.tryAcquire()) {
            throw new RuntimeFailure(RuntimeFailure.Reason.BACKPRESSURE);
        }
        var result = new WriteApplication(this, deadline, eligible);
        reserved.add(result);
        return result;
    }

    void bind(LogEntry entry, WriteApplication result) {
        if (bound.putIfAbsent(entry, result) != null) {
            throw new IllegalStateException("duplicate local write binding");
        }
    }

    WriteApplication find(LogEntry entry) {
        return bound.get(entry);
    }

    void published(LogEntry entry) {
        WriteApplication result = find(entry);
        if (result != null) {
            result.published();
        }
    }

    void invalidate() {
        reserved.forEach(WriteApplication::published);
    }

    void release(LogEntry entry, WriteApplication result) {
        if (entry != null) {
            bound.remove(entry, result);
        }
        reserved.remove(result);
        credits.release();
    }
}
