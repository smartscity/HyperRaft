package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import java.util.ArrayList;
import java.util.List;

/**
 * Allocates a term-scoped logical log tail without publishing local durability.
 *
 * <p>Only the protocol owner reserves indices. Immutable batches transfer receipt
 * ownership immediately to ordered storage; this object retains no waiting queue.
 */
final class LeaderLogReservations {
    private long term = -1;
    private long lastReservedIndex;

    Batch reserve(List<ReplicaInbox.Append> requests, long currentTerm, long durableIndex) {
        if (term != currentTerm) {
            term = currentTerm;
            lastReservedIndex = durableIndex;
        }
        lastReservedIndex = Math.max(lastReservedIndex, durableIndex);
        var entries = new ArrayList<LogEntry>(requests.size());
        for (var request : requests) {
            lastReservedIndex = Math.incrementExact(lastReservedIndex);
            var entry = new LogEntry(lastReservedIndex, currentTerm, request.payload());
            entries.add(entry);
            if (request.application() != null) {
                request.application().bind(entry);
            }
        }
        return new Batch(List.copyOf(entries), List.copyOf(requests));
    }

    /**
     * Immutable index-to-receipt identity, completed only on the protocol owner.
     */
    record Batch(List<LogEntry> entries, List<ReplicaInbox.Append> requests) {
        void complete() {
            for (int i = 0; i < entries.size(); i++) {
                requests.get(i).result().complete(entries.get(i));
            }
        }

        void fail(Throwable cause) {
            requests.forEach(request -> request.result().completeExceptionally(cause));
        }
    }
}
