package io.hyperraft.tools.concurrent.mailbox;

import com.lmax.disruptor.BusySpinWaitStrategy;
import com.lmax.disruptor.EventPoller;
import com.lmax.disruptor.InsufficientCapacityException;
import com.lmax.disruptor.RingBuffer;

import lombok.Getter;
import lombok.experimental.Accessors;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Adapts a Disruptor ring to exact-capacity, nonblocking publication and bounded draining.
 *
 * <p>Publication pins prevent close from leaving unpublished claims behind.
 * The consumer releases each slot before invoking application code, so a callback
 * can enqueue follow-up work and an exception cannot replay a consumed item.
 */
final class DisruptorMailbox<T> implements BatchMailbox<T> {
    private static final int CLOSED = Integer.MIN_VALUE;

    private static final class Slot<T> {
        private T value;
    }

    @Getter
    @Accessors(fluent = true)
    private final MailboxSpec specification;

    private final RingBuffer<Slot<T>> ring;
    private final EventPoller<Slot<T>> poller;
    private final AtomicInteger publishers = new AtomicInteger();
    private final AtomicInteger credits;
    private final int maxBatchSize;
    private T next;

    DisruptorMailbox(MailboxSpec specification) {
        this.specification = specification;
        int capacity = specification.capacity();
        int ringSize = capacity == 1 ? 1 : Integer.highestOneBit(capacity - 1) << 1;
        ring = RingBuffer.createMultiProducer(Slot::new, ringSize, new BusySpinWaitStrategy());
        poller = ring.newPoller();
        ring.addGatingSequences(poller.getSequence());
        credits = new AtomicInteger(capacity);
        maxBatchSize = specification.maxBatchSize();
    }

    @Override
    public int pending() {
        return specification.capacity() - credits.get();
    }

    @Override
    public boolean tryPublish(T item) {
        Objects.requireNonNull(item, "item");
        if (!enterPublisher()) {
            return false;
        }
        try {
            if (!claimCredit()) {
                return false;
            }
            long sequence;
            try {
                sequence = ring.tryNext();
            } catch (InsufficientCapacityException full) {
                credits.incrementAndGet();
                return false;
            }
            try {
                ring.get(sequence).value = item;
            } finally {
                ring.publish(sequence);
            }
            return true;
        } finally {
            publishers.decrementAndGet();
        }
    }

    @Override
    public int drain(Consumer<? super T> consumer) {
        Objects.requireNonNull(consumer, "consumer");
        int handled = 0;
        while (handled < maxBatchSize) {
            T item = poll();
            if (item == null) {
                break;
            }
            handled++;
            consumer.accept(item);
        }
        return handled;
    }

    @Override
    public void close() {
        publishers.getAndUpdate(value -> value | CLOSED);
        while (publishers.get() != CLOSED) {
            Thread.onSpinWait();
        }
    }

    private boolean enterPublisher() {
        int current;
        do {
            current = publishers.get();
            if (current < 0) {
                return false;
            }
        } while (!publishers.compareAndSet(current, current + 1));
        return true;
    }

    private boolean claimCredit() {
        int remaining;
        do {
            remaining = credits.get();
            if (remaining == 0) {
                return false;
            }
        } while (!credits.compareAndSet(remaining, remaining - 1));
        return true;
    }

    private T poll() {
        try {
            poller.poll(
                    (slot, sequence, endOfBatch) -> {
                        next = slot.value;
                        slot.value = null;
                        return false;
                    });
        } catch (Exception failure) {
            throw new IllegalStateException(
                    "mailbox polling failed: " + specification.name(), failure);
        }
        T item = next;
        next = null;
        if (item != null) {
            credits.incrementAndGet();
        }
        return item;
    }
}
