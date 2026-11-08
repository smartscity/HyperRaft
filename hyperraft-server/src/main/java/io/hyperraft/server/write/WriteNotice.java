package io.hyperraft.server.write;

import java.util.Queue;

/**
 * Coalesces notifications into at most one queued reference per admitted receipt.
 *
 * <p>Producers only enqueue and wake; the result worker consumes. Terminal closure
 * removes a stale reference before the admission owner returns its credit.
 */
final class WriteNotice {
    private final WriteReceipt receipt;
    private final Queue<WriteReceipt> ready;
    private final Runnable wake;
    private boolean queued;
    private boolean closed;

    WriteNotice(WriteReceipt receipt, Queue<WriteReceipt> ready, Runnable wake) {
        this.receipt = receipt;
        this.ready = ready;
        this.wake = wake;
    }

    synchronized void signal() {
        if (!closed && !queued) {
            queued = true;
            ready.add(receipt);
            wake.run();
        }
    }

    synchronized void consumed() {
        queued = false;
    }

    synchronized void close() {
        closed = true;
        if (queued) {
            ready.remove(receipt);
            queued = false;
        }
    }
}
