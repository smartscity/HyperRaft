package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Owns bounded logical reservations ahead of the durable log.
 *
 * <p>Only the Replica dispatcher accesses this object. At most two configured
 * batches wait here in addition to the one active storage batch. Reservations
 * never advance durable log state or complete caller receipts successfully.
 */
@lombok.RequiredArgsConstructor
final class PendingLeaderAppends {
    private final AppendSettings settings;
    private final ArrayDeque<Reserved> pending = new ArrayDeque<>();
    private long term = -1;
    private long lastReservedIndex;
    private long pendingBytes;

    /**
     * Reserves capacity for one maximal mailbox drain without removing ingress.
     */
    boolean hasCapacity() {
        return pending.size() + settings.maxEntries() <= 2 * settings.maxEntries()
                && pendingBytes + settings.maxBytes() <= 2L * settings.maxBytes();
    }

    /**
     * Binds requests to contiguous logical indices within one leadership term.
     */
    List<LogEntry> reserve(List<ReplicaInbox.Append> requests, long currentTerm, long durableIndex) {
        if (term != currentTerm) {
            fail(new RuntimeFailure(Reason.LEADERSHIP_CHANGED));
            term = currentTerm;
        }
        long addedBytes = requests.stream().mapToLong(request -> request.payload().length + 33L).sum();
        if (pending.size() + requests.size() > 2 * settings.maxEntries()
                || pendingBytes + addedBytes > 2L * settings.maxBytes()) {
            throw new RuntimeFailure(Reason.BACKPRESSURE);
        }
        lastReservedIndex = Math.max(lastReservedIndex, durableIndex);
        List<LogEntry> entries = new ArrayList<>(requests.size());
        for (ReplicaInbox.Append request : requests) {
            LogEntry entry = new LogEntry(Math.incrementExact(lastReservedIndex), currentTerm, request.payload());
            lastReservedIndex = entry.index();
            pending.addLast(new Reserved(request, entry));
            pendingBytes += entry.payloadLength() + 33L;
            entries.add(entry);
            if (request.application() != null) {
                request.application().bind(entry);
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Selects an ordered storage batch only when its preceding index is durable.
     *
     * <p>Intervening membership/snapshot mutations invalidate incompatible
     * reservations rather than writing across a gap or overwriting their indices.
     */
    Batch take(long currentTerm, long durableIndex) {
        if (pending.isEmpty()) {
            return null;
        }
        if (term != currentTerm || pending.getFirst().entry().index() != durableIndex + 1) {
            fail(new RuntimeFailure(Reason.LEADERSHIP_CHANGED));
            return null;
        }
        List<Reserved> selected = new ArrayList<>();
        int bytes = 0;
        while (!pending.isEmpty() && selected.size() < settings.maxEntries()) {
            Reserved next = pending.getFirst();
            int size = next.entry().payloadLength() + 33;
            if (bytes + size > settings.maxBytes()) {
                break;
            }
            selected.add(pending.removeFirst());
            bytes += size;
            pendingBytes -= size;
        }
        return new Batch(List.copyOf(selected));
    }

    /**
     * Rejects every unsent reservation and resets its logical epoch.
     */
    void fail(Throwable failure) {
        while (!pending.isEmpty()) {
            pending.removeFirst().request().result().completeExceptionally(failure);
        }
        pendingBytes = 0;
        lastReservedIndex = 0;
        term = -1;
    }

    private record Reserved(ReplicaInbox.Append request, LogEntry entry) {}

    /**
     * Carries immutable entries and the corresponding terminal receipt ownership.
     */
    record Batch(List<Reserved> reservations) {
        List<LogEntry> entries() {
            return reservations.stream().map(Reserved::entry).toList();
        }

        void complete() {
            reservations.forEach(item -> item.request().result().complete(item.entry()));
        }

        void fail(Throwable failure) {
            reservations.forEach(item -> item.request().result().completeExceptionally(failure));
        }
    }
}
