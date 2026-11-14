package io.hyperraft.runtime.replica;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;

/**
 * Dispatches local Replicas through one bounded, ready-and-timer execution owner.
 *
 * <p>Server may compose caller-driven duty with network polling or retain the
 * independent shared-executor entry. Neither owns Replica storage retirement.
 * Independent restart requires the preceding generation's real exit.
 */
public final class ReplicaDispatcher implements AutoCloseable {
    private List<ReplicaRuntime> replicas;
    private volatile ReplicaDispatchGeneration generation;

    public ReplicaDispatcher(List<ReplicaRuntime> replicas) {
        this.replicas = List.copyOf(replicas);
    }

    /**
     * Binds caller-driven ownership once without submitting a task.
     *
     * <p>Start Replicas first and supply a nonblocking wake callback. Driven
     * ownership cannot reopen or switch mode, including after close or failure.
     */
    public synchronized void open(Runnable wakeup) {
        Objects.requireNonNull(wakeup, "wakeup");
        if (generation != null) {
            throw new IllegalStateException("dispatcher ownership already claimed");
        }
        generation = new ReplicaDispatchGeneration(ReplicaDispatchGeneration.Mode.DRIVEN, wakeup);
        generation.attach(replicas);
    }

    /**
     * Publishes an already-started Replica before Server publishes its route.
     */
    public synchronized void add(ReplicaRuntime replica) {
        Objects.requireNonNull(replica, "replica");
        if (!replica.running() || generation == null || !generation.running() || replicas.contains(replica)) {
            throw new IllegalStateException("Replica cannot join dispatcher");
        }
        generation.add(replica);
        ArrayList<ReplicaRuntime> next = new ArrayList<>(replicas);
        next.add(replica);
        replicas = List.copyOf(next);
    }

    /**
     * Detaches future scheduling; a previously claimed owner turn may finish.
     *
     * <p>The lifecycle caller separately stops and drains the Replica. Late
     * signals keep their old ticket and cannot revive a removed registration.
     */
    public synchronized void remove(ReplicaRuntime replica) {
        Objects.requireNonNull(replica, "replica");
        if (generation != null) {
            generation.remove(replica);
        }
        ArrayList<ReplicaRuntime> next = new ArrayList<>(replicas);
        next.remove(replica);
        replicas = List.copyOf(next);
    }

    /**
     * Starts the compatibility loop on caller-owned shared execution resources.
     *
     * <p>Close-before-start remains harmless. Independent restart is allowed
     * only after its previous generation exited, without restarting Replicas.
     */
    public synchronized void start(ExecutorService resources) {
        Objects.requireNonNull(resources, "resources");
        if (generation != null) {
            if (generation.mode() == ReplicaDispatchGeneration.Mode.DRIVEN || generation.running()) {
                throw new IllegalStateException("dispatcher already running or caller-driven");
            }
            if (!generation.terminated()) {
                throw new IllegalStateException("prior generation still terminating");
            }
        }
        generation = new ReplicaDispatchGeneration(ReplicaDispatchGeneration.Mode.INDEPENDENT, null);
        generation.attach(replicas);
        generation.start(resources);
    }

    /**
     * Runs ready turns from exactly one caller and reports productive turns.
     *
     * <p>The positive count and System.nanoTime deadline prevent starting another
     * turn; a started transition is never preempted. Closed driven duty returns
     * zero. No Replica call runs under the scheduler monitor.
     */
    public int doWork(int maxTurns, long deadlineNanos) {
        ReplicaDispatchGeneration current = generation;
        if (current == null || current.mode() != ReplicaDispatchGeneration.Mode.DRIVEN) {
            throw new IllegalStateException("dispatcher is not caller-driven");
        }
        return current.doWork(maxTurns, deadlineNanos);
    }

    /**
     * Returns now for ready/due work, the next owner deadline, or Long.MAX_VALUE.
     */
    public long nextDeadlineNanos(long nowNanos) {
        ReplicaDispatchGeneration current = generation;
        return current == null ? Long.MAX_VALUE : current.nextDeadlineNanos(nowNanos);
    }

    /**
     * Captures this generation's read-only exit proof, independent of I/O drain.
     *
     * <p>Cancelling a derived future cannot complete the internal proof. A
     * captured proof never changes to describe a later independent restart.
     */
    public CompletionStage<Void> termination() {
        ReplicaDispatchGeneration current = generation;
        return current == null ? CompletableFuture.completedStage(null) : current.termination();
    }

    /**
     * Identifies self-close without exposing the worker or changing execution state.
     */
    public boolean onOwnerThread() {
        ReplicaDispatchGeneration current = generation;
        return current != null && current.onOwnerThread();
    }

    /**
     * Stops new claims and wakes the owner without waiting or stopping Replica I/O.
     */
    @Override
    public void close() {
        ReplicaDispatchGeneration current = generation;
        if (current != null) {
            current.close();
        }
    }
}
