package io.hyperraft.runtime.replica;

import java.util.ArrayDeque;

/**
 * Bounds retained commit receipts independently of physical commit execution.
 *
 * <p>The ordered storage queue invokes this owner under its monitor. Typed targets
 * may queue monotonically within one term; every queued, executing or completed
 * receipt consumes a credit until the owner collects it in FIFO order. Opaque
 * actions retain the serial execution gate. This object neither qualifies a
 * quorum nor publishes a durable commit index.
 */
final class CommitProgress {
    static final int CAPACITY = 32;

    private final ArrayDeque<OrderedStorageQueue.Ticket> receipts = new ArrayDeque<>();

    boolean hasCapacity() {
        return receipts.size() < CAPACITY;
    }

    boolean canSubmit() {
        return hasCapacity() && (receipts.isEmpty() || receipts.getLast().completion.isDone());
    }

    /**
     * Admits only a strictly newer typed target without changing executing work.
     *
     * <p>The retained tail supplies the highest typed target. An opaque action
     * has unknown semantics and remains a barrier until collected. Once receipts
     * are collected, the protocol owner's durable commit check covers history.
     */
    boolean canSubmit(long index, long term) {
        if (!hasCapacity() || index < 1 || term < 1) {
            return false;
        }
        if (receipts.isEmpty()) {
            return true;
        }
        return receipts.getLast().write instanceof StorageWrite.Commit commit
                && term == commit.term() && index > commit.index();
    }

    boolean canSubmit(StorageWrite write) {
        return write instanceof StorageWrite.Commit commit
                ? canSubmit(commit.index(), commit.term()) : canSubmit();
    }

    void admit(OrderedStorageQueue.Ticket ticket) {
        if (ticket.kind != OrderedStorageQueue.Kind.COMMIT || !canSubmit(ticket.write)) {
            throw new IllegalStateException("commit receipt outside its bounded execution lifetime");
        }
        receipts.addLast(ticket);
    }

    void collect(OrderedStorageQueue.Ticket ticket) {
        if (receipts.peekFirst() != ticket || !ticket.completion.isDone()) {
            throw new IllegalStateException("commit receipts must complete in admission order");
        }
        receipts.removeFirst();
    }

    void rejectLatest(OrderedStorageQueue.Ticket ticket) {
        if (receipts.peekLast() != ticket) {
            throw new IllegalStateException("rejected commit is not the latest admission");
        }
        receipts.removeLast();
    }

    void clear() {
        receipts.clear();
    }
}
