package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.tools.concurrent.mailbox.BatchMailbox;
import io.hyperraft.tools.concurrent.mailbox.DisruptorMailboxFactory;
import io.hyperraft.tools.concurrent.mailbox.MailboxSpec;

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
    private final BatchMailbox<Accepted> mailbox;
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
        mailbox = DisruptorMailboxFactory.INSTANCE.create(
                new MailboxSpec("replica-appends", settings.capacity(), 1));
    }

    boolean offer(ReplicaInbox.Append request) {
        int size = size(request);
        if (count == settings.capacity() || bytes + size > settings.queuedBytes()) {
            return false;
        }
        if (!mailbox.tryPublish(new Accepted(request, clock.getAsLong()))) {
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

    List<ReplicaInbox.Append> drain(Seal seal, long requiredTerm) {
        if (count == 0) {
            return List.of();
        }
        while (building.size() < settings.maxEntries()) {
            if (head == null) {
                mailbox.drain(value -> head = value);
            }
            if (head == null || batchBytes + size(head.request()) > settings.maxBytes()) {
                break;
            }
            building.add(head);
            batchBytes += size(head.request());
            head = null;
        }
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
        if (requiredTerm >= 0 && building.stream().anyMatch(item -> !item.request().acceptsTerm(requiredTerm))) {
            return List.of();
        }
        List<ReplicaInbox.Append> result = building.stream().map(Accepted::request).toList();
        long now = clock.getAsLong();
        building.forEach(value -> waitObserver.accept(Math.max(0, now - value.admittedAt())));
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
        while (mailbox.drain(value -> reject.accept(value.request())) != 0) {
            // All publications are serialized by ReplicaInbox, including stop.
        }
        count = 0;
        bytes = 0;
        batchBytes = 0;
    }

    private static int size(ReplicaInbox.Append request) {
        return request.payload().length + 33;
    }
}
