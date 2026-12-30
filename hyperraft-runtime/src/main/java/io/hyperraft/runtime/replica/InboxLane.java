package io.hyperraft.runtime.replica;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * Fixed-capacity FIFO confined to the owning {@link ReplicaInbox} monitor.
 *
 * <p>All operations, including inspection during shutdown and ACK collection,
 * require that monitor. An array deque reserves the entire lane up front.
 * Rejecting at capacity prevents it from growing during admission.
 */
final class InboxLane<E> implements InboxFifo<E> {
    private final Queue<E> items;
    private final int capacity;
    private final boolean confined;

    InboxLane(int capacity, boolean confined) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("positive capacity required");
        }
        this.capacity = capacity;
        this.confined = confined;
        this.items = confined ? new ArrayDeque<>(capacity) : new ArrayBlockingQueue<>(capacity);
    }

    @Override
    public boolean offer(E item) {
        if (confined && items.size() >= capacity) {
            return false;
        }
        return items.offer(item);
    }

    /**
     * Inspects a confined prefix without transferring any item. The predicate
     * runs under the admission lock and must not modify this lane.
     */
    boolean matchesPrefix(int length, java.util.function.Predicate<E> matches) {
        if (!confined || length <= 0 || items.size() < length) {
            return false;
        }
        for (E item : items) {
            if (!matches.test(item)) {
                return false;
            }
            if (--length == 0) {
                return true;
            }
        }
        return false;
    }

    E peek() {
        return items.peek();
    }

    @Override
    public E poll() {
        return items.poll();
    }

    void remove() {
        items.remove();
    }

    int size() {
        return items.size();
    }

    boolean isEmpty() {
        return items.isEmpty();
    }
}
