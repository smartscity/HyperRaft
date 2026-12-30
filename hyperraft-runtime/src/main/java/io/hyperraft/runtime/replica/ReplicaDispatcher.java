package io.hyperraft.runtime.replica;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

/**
 * Runs all local Group replicas serially on one Server-owned execution task.
 */
public final class ReplicaDispatcher implements AutoCloseable {
    private volatile List<ReplicaRuntime> replicas;
    private final ReplicaIdlePolicy idle;
    private volatile boolean running;
    private Future<?> execution;
    private PublicationLane publications;

    public ReplicaDispatcher(List<ReplicaRuntime> replicas) {
        this.replicas = List.copyOf(replicas);
        idle = ReplicaIdlePolicy.configured(() -> this.replicas);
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
        idle.rosterChanged();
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
        idle.rosterChanged();
    }

    public synchronized void start(ExecutorService resources) {
        if (running) {
            throw new IllegalStateException("dispatcher already running");
        }
        Objects.requireNonNull(resources, "resources");
        publications = WriteTuning.coordinated() ? new PublicationLane() : null;
        running = true;
        try {
            execution = resources.submit(this::run);
        } catch (RuntimeException exception) {
            running = false;
            if (publications != null) {
                publications.close();
                publications = null;
            }
            throw exception;
        }
    }

    private void run() {
        var lane = publications;
        List<ReplicaRuntime> installed = null;
        while (running && !Thread.currentThread().isInterrupted()) {
            if (lane != null) {
                lane.completions().beginPass();
            }
            ReplicaTurn progress = ReplicaTurn.IDLE;
            var pass = replicas;
            if (lane != null && installed != pass) {
                for (var replica : pass) {
                    replica.routePublications(lane);
                }
                installed = pass;
            }
            for (int i = 0; i < pass.size(); i++) {
                if (!running) {
                    return;
                }
                ReplicaRuntime replica = pass.get(i);
                progress = progress.merge(replica.stepTurn());
            }
            if (running) {
                if (lane != null) {
                    lane.completions().finishPass(idle, pass, progress);
                } else if (progress == ReplicaTurn.IDLE) {
                    idle.pause(pass);
                }
            }
        }
    }

    @Override
    public void close() {
        PublicationLane lane;
        synchronized (this) {
            running = false;
            if (execution != null) {
                execution.cancel(true);
            }
            lane = publications;
            publications = null;
        }
        if (lane != null) {
            lane.close();
        }
    }
}
