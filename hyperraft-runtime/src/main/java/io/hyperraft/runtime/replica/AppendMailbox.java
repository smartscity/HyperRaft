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
 * charged until handoff to the separately bounded ordered storage queue.
 */
final class AppendMailbox {
    private record Accepted(ReplicaInbox.Append request, long admittedAt) {}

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
        return drain(new AppendCapacity(settings.maxEntries(), settings.maxBytes()));
    }

    /**
     * Drains only the retained-storage credits currently available to the owner.
     * A partially available window does not require one full maximum-size batch.
     */
    List<ReplicaInbox.Append> drain(AppendCapacity capacity) {
        int entryLimit = Math.min(settings.maxEntries(), capacity.entries());
        long byteLimit = Math.min(settings.maxBytes(), capacity.bytes());
        if (!capacity.available() || building.size() > entryLimit || batchBytes > byteLimit) {
            return List.of();
        }
        while (building.size() < entryLimit) {
            if (head == null) {
                mailbox.drain(value -> head = value);
            }
            if (head == null || batchBytes + size(head.request()) > byteLimit) {
                break;
            }
            building.add(head);
            batchBytes += size(head.request());
            head = null;
        }
        if (building.isEmpty()) {
            return List.of();
        }
        boolean full = building.size() == entryLimit
                || head != null || batchBytes == byteLimit
                || count == settings.capacity() || bytes == settings.queuedBytes();
        if (!full && clock.getAsLong() - building.getFirst().admittedAt()
                < settings.maxWait().toNanos()) {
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
