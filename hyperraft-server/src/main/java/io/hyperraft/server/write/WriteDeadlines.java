package io.hyperraft.server.write;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Owns a bounded, identity-indexed deadline heap for one serialized write owner.
 *
 * <p>Updating or retiring an admitted item never scans the heap. The caller owns
 * synchronization; an item's identity remains registered until explicit removal.
 */
final class WriteDeadlines<T> {
    private final int capacity;
    private final ArrayList<Entry<T>> heap = new ArrayList<>();
    private final Map<T, Entry<T>> entries = new IdentityHashMap<>();

    WriteDeadlines(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("deadline capacity");
        }
        this.capacity = capacity;
    }

    void schedule(T item, long deadline) {
        Objects.requireNonNull(item, "item");
        Entry<T> entry = entries.get(item);
        if (entry == null) {
            if (heap.size() == capacity) {
                throw new IllegalStateException("write deadline capacity exceeded");
            }
            entry = new Entry<>(item, deadline, heap.size());
            entries.put(item, entry);
            heap.add(entry);
            rise(entry.position);
        } else {
            long previous = entry.deadline;
            entry.deadline = deadline;
            if (deadline < previous) {
                rise(entry.position);
            } else {
                sink(entry.position);
            }
        }
    }

    boolean remove(T item) {
        Entry<T> removed = entries.remove(item);
        if (removed == null) {
            return false;
        }
        int position = removed.position;
        Entry<T> last = heap.remove(heap.size() - 1);
        if (last != removed) {
            heap.set(position, last);
            last.position = position;
            if (position > 0 && before(last, heap.get((position - 1) / 2))) {
                rise(position);
            } else {
                sink(position);
            }
        }
        return true;
    }

    T first() {
        return heap.isEmpty() ? null : heap.get(0).item;
    }

    long nextDeadline() {
        return heap.isEmpty() ? Long.MAX_VALUE : heap.get(0).deadline;
    }

    int size() {
        return heap.size();
    }

    private void rise(int position) {
        while (position > 0) {
            int parent = (position - 1) / 2;
            if (!before(heap.get(position), heap.get(parent))) {
                return;
            }
            swap(position, parent);
            position = parent;
        }
    }

    private void sink(int position) {
        while (position * 2 + 1 < heap.size()) {
            int child = position * 2 + 1;
            if (child + 1 < heap.size() && before(heap.get(child + 1), heap.get(child))) {
                child++;
            }
            if (!before(heap.get(child), heap.get(position))) {
                return;
            }
            swap(position, child);
            position = child;
        }
    }

    private boolean before(Entry<T> left, Entry<T> right) {
        return left.deadline < right.deadline;
    }

    private void swap(int left, int right) {
        Entry<T> first = heap.get(left);
        Entry<T> second = heap.get(right);
        heap.set(left, second);
        heap.set(right, first);
        second.position = left;
        first.position = right;
    }

    private static final class Entry<T> {
        private final T item;
        private long deadline;
        private int position;

        private Entry(T item, long deadline, int position) {
            this.item = item;
            this.deadline = deadline;
            this.position = position;
        }
    }
}
