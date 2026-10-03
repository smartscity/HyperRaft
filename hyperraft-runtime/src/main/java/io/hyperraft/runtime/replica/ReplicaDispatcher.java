package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

/**
 * Runs all local Group replicas serially on one Server-owned execution task.
 */
public final class ReplicaDispatcher implements AutoCloseable {
    private final List<ReplicaRuntime> replicas;
    private volatile boolean running;
    private Future<?> execution;

    public ReplicaDispatcher(List<ReplicaRuntime> replicas) {
        this.replicas = List.copyOf(replicas);
        if (this.replicas.isEmpty()) {
            throw new IllegalArgumentException("at least one local replica is required");
        }
    }

    public synchronized void start(ExecutorService resources) {
        if (running) {
            throw new IllegalStateException("dispatcher already running");
        }
        Objects.requireNonNull(resources, "resources");
        running = true;
        try {
            execution = resources.submit(this::run);
        } catch (RuntimeException exception) {
            running = false;
            throw exception;
        }
    }

    private void run() {
        while (running && !Thread.currentThread().isInterrupted()) {
            boolean progress = false;
            for (ReplicaRuntime replica : replicas) {
                if (!running) {
                    return;
                }
                progress |= replica.step();
            }
            if (!progress) {
                LockSupport.parkNanos(200_000);
            }
        }
    }

    @Override
    public synchronized void close() {
        running = false;
        if (execution != null) {
            execution.cancel(true);
        }
    }
}
