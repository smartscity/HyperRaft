package io.hyperraft.storage.log;

import io.hyperraft.storage.file.StorageIoFailure;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;

/**
 * Owns a fixed heap-buffer budget shared by synchronous log mutation callers.
 *
 * <p>Acquisition may wait only on storage/recovery workers. Outstanding acquisition
 * ownership includes waiters and leases, preventing premature close between a
 * return and a waiter's reacquisition. The monitor never covers encoding or I/O.
 */
public final class LogWriteBuffers implements AutoCloseable {
    public static final int BUFFER_BYTES = 64 * 1024;
    private final ArrayDeque<ByteBuffer> available;
    private int outstanding;
    private boolean closed;

    /**
     * Prepares one to four fixed-size slots without allocating a worker or fallback pool.
     */
    public LogWriteBuffers(int slots) {
        if (slots < 1 || slots > 4) {
            throw new IllegalArgumentException("log write buffer slots must be 1..4");
        }
        available = new ArrayDeque<>(slots);
        for (int i = 0; i < slots; i++) {
            available.add(ByteBuffer.allocate(BUFFER_BYTES));
        }
    }

    /**
     * Borrows one slot, retaining an outstanding obligation while capacity is unavailable.
     *
     * <p>Interruption restores the flag and fails explicitly; it never falls back to
     * allocation or silently abandons accepted log work. The caller releases the
     * returned lease after synchronous writes consume its bytes, before forcing disk.
     */
    public synchronized Lease acquire() {
        if (closed) {
            throw new IllegalStateException("log write buffers closed");
        }
        outstanding++;
        boolean acquired = false;
        try {
            while (available.isEmpty()) {
                wait();
            }
            Lease lease = new Lease(this, available.removeFirst());
            acquired = true;
            return lease;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new StorageIoFailure("interrupted waiting for log write buffer", failure);
        } finally {
            if (!acquired) {
                outstanding--;
                notifyAll();
            }
        }
    }

    private synchronized void release(ByteBuffer buffer) {
        buffer.clear().order(ByteOrder.BIG_ENDIAN);
        available.addLast(buffer);
        outstanding--;
        notifyAll();
    }

    synchronized int outstandingAcquisitions() {
        return outstanding;
    }

    /**
     * Closes only after every acquisition and lease has retired.
     *
     * <p>An early close is rejected without changing lifecycle or buffer ownership,
     * so accepted waiting callers remain usable and a later close can succeed.
     */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        if (outstanding != 0) {
            throw new IllegalStateException("log write buffer acquisitions still outstanding");
        }
        closed = true;
        available.clear();
    }

    /**
     * Owns exclusive access to one slot until an idempotent return.
     *
     * <p>The mutation caller alone uses the buffer; it must not retain the view after
     * close. Closing from another thread is permitted only after that use has ended.
     */
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Lease implements AutoCloseable {
        private final LogWriteBuffers owner;
        private ByteBuffer buffer;

        /**
         * Returns the exclusively borrowed encoding target while the lease remains open.
         */
        public synchronized ByteBuffer buffer() {
            if (buffer == null) {
                throw new IllegalStateException("log write buffer lease returned");
            }
            return buffer;
        }

        @Override
        public synchronized void close() {
            if (buffer != null) {
                ByteBuffer returned = buffer;
                buffer = null;
                owner.release(returned);
            }
        }
    }
}
