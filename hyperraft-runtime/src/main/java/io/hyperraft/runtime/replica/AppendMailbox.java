package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.config.AppendSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Owns append byte credits and the batch under construction, without a worker.
 *
 * <p>The inbox serializes producers, drain and shutdown. At most one bounded
 * batch and one look-ahead request are retained outside the ring. Credits stay
 * charged until handoff. The optional pipeline retains at most two batches
 * per physical publication and up to two full successors on the dispatcher.
 */
final class AppendMailbox {
    private record Accepted(ReplicaInbox.Append request, long admittedAt) {}

    /**
     * Selects which partial batches may leave the mailbox after their
     * admission deadline. The original carrier policy requires a large
     * partial successor. Full batches and credit pressure always take priority.
     */
    enum Seal {
        DUE,
        FULL,
        COMMIT_CARRIER;

        boolean allowsPartial(AppendSettings settings, int entries, int bytes) {
            return this == DUE || this == COMMIT_CARRIER
                    && (entries * 4 >= settings.maxEntries() * 3 || bytes * 4 >= settings.maxBytes() * 3);
        }
    }

    private final java.util.function.LongConsumer waitObserver;
    private final AppendSettings settings;
    private final LongSupplier clock;
    private final InboxFifo<Accepted> mailbox;
    private final List<Accepted> building = new ArrayList<>();
    private Accepted head;
    private int count;
    private long bytes;
    private int batchBytes;

    AppendMailbox(AppendSettings settings, LongSupplier clock) {
        this(settings, clock, ignored -> {});
    }

    AppendMailbox(AppendSettings settings, LongSupplier clock,
                  java.util.function.LongConsumer waitObserver) {
        this.waitObserver = waitObserver;
        this.settings = settings;
        this.clock = clock;
        mailbox = InboxFifo.appendLane(settings.capacity(), WriteTuning.coordinated());
    }

    boolean offer(ReplicaInbox.Append request) {
        int size = size(request);
        if (count == settings.capacity() || bytes + size > settings.queuedBytes()) {
            return false;
        }
        if (!mailbox.offer(new Accepted(request, clock.getAsLong()))) {
            return false;
        }
        count++;
        bytes += size;
        return true;
    }

    List<ReplicaInbox.Append> drain() {
        return drain(Seal.DUE, -1);
    }

    boolean isEmpty() {
        return count == 0;
    }

    /**
     * Wakes the dispatcher for a sealable batch even when it is waiting for
     * an earlier ACK. This is only a hint. Term and seal checks remain in drain.
     */
    boolean readyForReservation() {
        return count >= settings.maxEntries() || bytes >= settings.maxBytes()
                || count == settings.capacity() || bytes == settings.queuedBytes();
    }

    boolean atEntryLimit(int entries) {
        return entries == settings.maxEntries();
    }

    /**
     * Transfers only a full batch. When a term is required, leave the whole
     * batch in place if rejection would run callbacks ahead of its predecessor.
     * A negative term permits ordinary filtering after extraction.
     */
    List<ReplicaInbox.Append> drainFull(long requiredTerm) {
        return drain(Seal.FULL, requiredTerm);
    }

    /**
     * Inspect only a partial successor. Moving records into the existing
     * builder preserves admission time, FIFO order and every byte credit.
     * The caller holds the inbox monitor throughout inspection.
     */
    boolean partialFor(long term) {
        if (isEmpty() || readyForReservation()) {
            return false;
        }
        assemble();
        for (int i = 0; i < building.size(); i++) {
            if (!building.get(i).request().acceptsTerm(term)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Sample only the compatible builder inspected under the same inbox lock.
     * The mailbox retains all entries, their original wait and byte credits.
     */
    PriorApplyTurn.Sample arrivals() {
        return PriorApplyTurn.ArrivalSpan.measure(building.getFirst().admittedAt(),
                building.getLast().admittedAt(), building.size(), settings.maxEntries());
    }

    /**
     * Claims exactly two adjacent full batches or none. The first batch may
     * already occupy the builder. The second stays in the confined FIFO until
     * both batches pass the same term and independent byte limits.
     */
    Pair takePair(long term) {
        int width = HotRefill.ENTRIES;
        if (settings.maxEntries() != width || count < 2 * width
                || !(mailbox instanceof InboxLane<Accepted> lane)) {
            return null;
        }
        assemble();
        if (head != null || building.size() != width) {
            return null;
        }
        int limit = Math.min(48 * 1024, settings.maxBytes());
        var first = new BatchFit(term, limit);
        for (var item : building) {
            if (!first.test(item)) {
                return null;
            }
        }
        if (!lane.matchesPrefix(width, new BatchFit(term, limit))) {
            return null;
        }
        return new Pair(drainFull(term), drainFull(term));
    }

    record Pair(List<ReplicaInbox.Append> first, List<ReplicaInbox.Append> second) {}

    /**
     * A per-inspection budget. No cursor or byte credit escapes the monitor.
     */
    @lombok.AllArgsConstructor
    private static final class BatchFit implements java.util.function.Predicate<Accepted> {
        private final long term;
        private int remaining;

        @Override
        public boolean test(Accepted item) {
            var request = item.request();
            remaining -= size(request);
            return remaining >= 0 && request.payload().length <= 32 * 1024 && request.acceptsTerm(term);
        }
    }

    /**
     * Leave a byte-sealed or partially assembled suffix in place. Only a
     * whole RPC may extend the primary pair, including under capacity pressure.
     */
    List<ReplicaInbox.Append> drainSuffix(long term) {
        if (!atEntryLimit(HotRefill.ENTRIES) || count < HotRefill.ENTRIES) {
            return List.of();
        }
        assemble();
        if (building.size() != HotRefill.ENTRIES) {
            return List.of();
        }
        var fits = new BatchFit(term, 48 * 1024);
        for (var item : building) {
            if (!fits.test(item)) {
                return List.of();
            }
        }
        return drainFull(term);
    }

    private void assemble() {
        while (building.size() < settings.maxEntries()) {
            if (head == null) {
                head = mailbox.poll();
            }
            if (head == null || batchBytes + size(head.request()) > settings.maxBytes()) {
                break;
            }
            building.add(head);
            batchBytes += size(head.request());
            head = null;
        }
    }

    List<ReplicaInbox.Append> drain(Seal seal, long requiredTerm) {
        if (count == 0 || (seal == Seal.FULL && !readyForReservation())) {
            return List.of();
        }
        assemble();
        if (building.isEmpty()) {
            return List.of();
        }
        boolean full = building.size() == settings.maxEntries()
                || head != null || batchBytes == settings.maxBytes()
                || count == settings.capacity() || bytes == settings.queuedBytes();
        if (!full && (!seal.allowsPartial(settings, building.size(), batchBytes)
                || clock.getAsLong() - building.getFirst().admittedAt()
                < settings.maxWait().toNanos())) {
            return List.of();
        }
        var drained = new ArrayList<ReplicaInbox.Append>(building.size());
        for (var item : building) {
            if (requiredTerm >= 0 && !item.request().acceptsTerm(requiredTerm)) {
                return List.of();
            }
            drained.add(item.request());
        }
        var result = List.copyOf(drained);
        long now = clock.getAsLong();
        for (var item : building) {
            waitObserver.accept(Math.max(0, now - item.admittedAt()));
        }
        count -= result.size();
        bytes -= batchBytes;
        building.clear();
        batchBytes = 0;
        return result;
    }

    void discard(Consumer<ReplicaInbox.Append> reject) {
        building.forEach(value -> reject.accept(value.request()));
        building.clear();
        if (head != null) {
            reject.accept(head.request());
            head = null;
        }
        for (Accepted item = mailbox.poll(); item != null; item = mailbox.poll()) {
            reject.accept(item.request());
        }
        count = 0;
        bytes = 0;
        batchBytes = 0;
    }

    private static int size(ReplicaInbox.Append request) {
        return request.payload().length + 33;
    }
}
