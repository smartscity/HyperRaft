package io.hyperraft.runtime.replica;

import java.util.ArrayDeque;

/**
 * Bounds retained commit receipts independently of physical commit execution.
 *
 * <p>The ordered storage queue invokes this owner under its monitor. At most one
 * retained commit may still be queued or executing; completed receipts retain
 * their credits until the protocol owner collects them in FIFO order. Completion
 * of an older receipt never clears the identity of newer work. This object does
 * not qualify a quorum or publish a durable commit index.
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

    void admit(OrderedStorageQueue.Ticket ticket) {
        if (!canSubmit() || ticket.kind != OrderedStorageQueue.Kind.COMMIT) {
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
