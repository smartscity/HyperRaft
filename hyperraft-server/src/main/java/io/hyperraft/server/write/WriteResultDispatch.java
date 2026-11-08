package io.hyperraft.server.write;

import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Owns one sleeping result worker shared by every Group in a typed Server.
 *
 * <p>Notifications coalesce into one wake permit. The worker waits until an event
 * or the nearest receipt deadline; it never polls commit or Apply progress.
 */
final class WriteResultDispatch implements AutoCloseable {
    private final Semaphore available = new Semaphore(0);
    private final LongSupplier drain;
    private ManagedExecutor worker;
    private volatile boolean running;

    WriteResultDispatch(LongSupplier drain) {
        this.drain = drain;
    }

    synchronized void start() {
        if (worker != null) {
            throw new IllegalStateException("write dispatcher already started");
        }
        worker = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-write-results", 1, 1, ShutdownPolicy.DRAIN));
        running = true;
        worker.executor().execute(this::run);
    }

    void wake() {
        synchronized (available) {
            if (available.availablePermits() == 0) {
                available.release();
            }
        }
    }

    private void run() {
        while (running) {
            long deadline = drain.getAsLong();
            if (!running) {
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
    public void close() {
        running = false;
        wake();
        ManagedExecutor owned;
        synchronized (this) {
            owned = worker;
        }
        if (owned != null) {
            owned.close();
        }
    }
}
