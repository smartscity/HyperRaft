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
    private volatile List<ReplicaRuntime> replicas;
    private volatile boolean running;
    private Future<?> execution;

    public ReplicaDispatcher(List<ReplicaRuntime> replicas) {
        this.replicas = List.copyOf(replicas);
    }

    /**
     * Publishes a started Replica to the shared polling lane.
     *
     * <p>The caller owns construction and startup. A copy-on-write roster lets
     * the dispatcher finish an already captured pass without holding a lock
     * across protocol work.
     */
    public synchronized void add(ReplicaRuntime replica) {
        Objects.requireNonNull(replica, "replica");
        if (!replica.running() || !running || replicas.contains(replica)) {
            throw new IllegalStateException("Replica cannot join dispatcher");
        }
        java.util.ArrayList<ReplicaRuntime> next = new java.util.ArrayList<>(replicas);
        next.add(replica);
        replicas = List.copyOf(next);
    }

    /**
     * Stops scheduling a Replica; an already captured pass may still step it.
     *
     * <p>The lifecycle owner must stop the Replica after removing it. Its
     * serial step and stop methods prevent a concurrent protocol step from
     * crossing the stop boundary.
     */
    public synchronized void remove(ReplicaRuntime replica) {
        Objects.requireNonNull(replica, "replica");
        if (!replicas.contains(replica)) {
            return;
        }
        java.util.ArrayList<ReplicaRuntime> next = new java.util.ArrayList<>(replicas);
        next.remove(replica);
        replicas = List.copyOf(next);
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
