package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.DiagnosticSpan;
import io.hyperraft.storage.log.LogStorage;
import java.util.Collections;
import java.util.Iterator;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;

/**
 * Reads entries for one ordered drain on the State worker. ApplyGroup
 * remains responsible for commit, lifecycle and exact failure positions.
 */
@FunctionalInterface
interface CommittedLogReader {
    /**
     * Reads the next committed identity or returns null for a missing entry.
     */
    LogEntry read(long index, long committed, int remaining);

    /**
     * Samples the policy once at Group construction. Single reads are
     * stateless. Each cached drain gets an independent, short-lived cursor.
     */
    static Supplier<CommittedLogReader> select(LogStorage log, GroupId group) {
        CommittedLogReader single = (index, committed, remaining) -> {
            try (var span = DiagnosticSpan.start("APPLY_READ", "", group.value(), 0, index)) {
                return log.entry(index).orElse(null);
            }
        };
        return Boolean.getBoolean("hyperraft.experimental.applyBatchRead")
                || Boolean.getBoolean("hyperraft.experimental.coordinatedWrites")
                ? () -> new Cached(log, group, single) : () -> single;
    }

    /**
     * Never speculates about a cold entry. A miss uses exact single reads
     * through the requested end, including any failure at a later index.
     */
    @RequiredArgsConstructor
    final class Cached implements CommittedLogReader {
        private static final int MAX_ENTRIES = 32;
        private final LogStorage log;
        private final GroupId group;
        private final CommittedLogReader single;
        private Iterator<LogEntry> entries = Collections.emptyIterator();
        private long through;

        @Override
        public LogEntry read(long index, long committed, int remaining) {
            if (index > through && index < committed && remaining > 1) {
                int limit = Math.min(remaining, MAX_ENTRIES);
                through = index + Math.min(committed - index, limit - 1L);
                try (var span = DiagnosticSpan.start("APPLY_BATCH_READ", "", group.value(), 0, index)) {
                    entries = log.tryReadCommittedBatch(index, through);
                }
            }
            if (index <= through && entries.hasNext()) {
                return entries.next();
            }
            return single.read(index, committed, remaining);
        }
    }
}
