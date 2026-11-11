package io.hyperraft.server.write;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Owns one result stripe's event loop and coalesced wake permit.
 *
 * <p>The enclosing tracker supplies a shared managed pool. This object creates
 * no threads and sleeps until an event or the nearest indexed deadline.
 */
final class WriteResultDispatch implements AutoCloseable {
    private enum Lifecycle {
        NEW,
        RUNNING,
        STOPPED
    }

    private final Semaphore available = new Semaphore(0);
    private final LongSupplier drain;
    private volatile Lifecycle lifecycle = Lifecycle.NEW;

    WriteResultDispatch(LongSupplier drain) {
        this.drain = drain;
    }

    synchronized void start(ExecutorService workers) {
        if (lifecycle != Lifecycle.NEW) {
            throw new IllegalStateException("write dispatcher already started or stopped");
        }
        lifecycle = Lifecycle.RUNNING;
        try {
            workers.execute(this::run);
        } catch (RuntimeException failure) {
            lifecycle = Lifecycle.STOPPED;
            throw failure;
        }
    }

    void wake() {
        synchronized (available) {
            if (available.availablePermits() == 0) {
                available.release();
            }
        }
    }

    private void run() {
        while (lifecycle == Lifecycle.RUNNING) {
            long deadline = drain.getAsLong();
            if (lifecycle != Lifecycle.RUNNING) {
                break;
            }
            try {
                if (deadline == Long.MAX_VALUE) {
                    available.acquire();
                } else {
                    available.tryAcquire(Math.max(0, deadline - System.nanoTime()),
                            TimeUnit.NANOSECONDS);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    @Override
    public synchronized void close() {
        lifecycle = Lifecycle.STOPPED;
        wake();
    }
}
