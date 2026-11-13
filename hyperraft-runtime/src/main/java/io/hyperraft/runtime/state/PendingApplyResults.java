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
    private final ConcurrentHashMap<EntryIdentity, WriteApplication> bound = new ConcurrentHashMap<>();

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
        if (bound.putIfAbsent(new EntryIdentity(entry), result) != null) {
            throw new IllegalStateException("duplicate local write binding");
        }
    }

    WriteApplication find(LogEntry entry) {
        return bound.get(new EntryIdentity(entry));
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
            bound.remove(new EntryIdentity(entry), result);
        }
        reserved.remove(result);
        credits.release();
    }

    /**
     * Selects a local binding by scalar hash while retaining full entry equality.
     *
     * <p>Hashing never copies or scans the payload and does not box scalar values.
     * A candidate still has to match index, term, kind and every payload byte;
     * sharing an index never makes a different entry eligible for a local result.
     * Distinct old/new identities may coexist until their waiters are retired.
     */
    private record EntryIdentity(LogEntry entry) {
        @Override
        public int hashCode() {
            int hash = Long.hashCode(entry.index());
            hash = 31 * hash + Long.hashCode(entry.term());
            return 31 * hash + entry.kind().hashCode();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof EntryIdentity identity
                    && (entry == identity.entry || entry.equals(identity.entry));
        }
    }
}
