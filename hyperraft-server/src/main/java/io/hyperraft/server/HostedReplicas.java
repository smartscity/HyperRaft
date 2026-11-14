package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.runtime.replica.ReplicaRuntime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;

/**
 * Composite of locally hosted replicas, preserving one shared serial dispatcher.
 *
 * <p>Peer routing is withdrawn before retirement. The retirement owner retains
 * removed Replicas until accepted I/O has actually exited, including a concurrent
 * whole-Server shutdown. Waiting never holds this composite's monitor.
 */
final class HostedReplicas {
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ReplicaDispatcher dispatcher;
    private final ReplicaRetirements retirements = new ReplicaRetirements();
    private ExecutorService resources;

    HostedReplicas(Map<GroupId, ReplicaRuntime> replicas) {
        this.replicas = new LinkedHashMap<>(replicas);
        dispatcher = new ReplicaDispatcher(this.replicas.values().stream().toList());
    }

    synchronized void start(ExecutorService resources) {
        if (this.resources != null || !retirements.open()) {
            throw new IllegalStateException("hosted Replicas already started or stopped");
        }
        this.resources = resources;
        replicas.values().forEach(replica -> replica.start(resources));
    }

    void dispatch(ExecutorService resources) {
        dispatcher.start(resources);
    }

    /**
     * Supplies the single roster dispatcher to Server's endpoint execution strategy.
     */
    ReplicaDispatcher dispatcher() {
        return dispatcher;
    }

    void quiesce() {
        dispatcher.close();
    }

    /**
     * Stops new hosting and initiates existing retirement stages without awaiting I/O.
     *
     * <p>The failed peer owner may call this method. Every later shutdown/unhost
     * retains the same retirement identities; storage is not safe to close merely
     * because these stages have been requested. No roster monitor covers stop calls.
     */
    void beginRetirement() {
        List<ReplicaRetirement> pending = requestRetirement();
        try {
            dispatcher.close();
        } finally {
            pending.forEach(ReplicaRetirement::start);
        }
    }

    private List<ReplicaRetirement> requestRetirement() {
        synchronized (this) {
            resources = null;
            return retirements.beginStop(replicas.values());
        }
    }

    /**
     * Stops every Replica and awaits all accepted I/O and install cleanup.
     *
     * <p>The lifecycle caller must run outside the protocol dispatcher and retain
     * execution resources until this method returns. Exceptional stage completion
     * proves exit but is still reported; a synchronous failure or cancellation
     * never authorizes closing the underlying logs.
     */
    void stop() {
        List<ReplicaRetirement> pending = requestRetirement();
        RuntimeException failure = null;
        try {
            dispatcher.close();
        } catch (RuntimeException cause) {
            failure = new IllegalStateException("Replica dispatcher shutdown failed", cause);
        }
        pending.forEach(ReplicaRetirement::start);
        for (ReplicaRetirement retirement : pending) {
            Retirement outcome = retirement.await();
            if (outcome.failure() != null) {
                if (failure == null) {
                    failure = new IllegalStateException("Replica shutdown reported failures");
                }
                failure.addSuppressed(outcome.failure());
            }
        }
        retirements.finishStop();
        if (failure != null) {
            throw failure;
        }
    }

    boolean storageDrained() {
        return retirements.drained();
    }

    synchronized boolean running() {
        return retirements.open() && replicas.values().stream().allMatch(ReplicaRuntime::running);
    }

    synchronized Map<GroupId, ReplicaRuntime> view() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(replicas));
    }

    synchronized ReplicaRuntime find(GroupId groupId) {
        return replicas.get(groupId);
    }

    /**
     * Starts and publishes one assembled Group Replica exactly once.
     *
     * <p>The caller must have registered apply and Snapshot state and made
     * restart recovery durable before invoking this method.
     */
    synchronized void host(GroupId groupId, ReplicaRuntime replica) {
        if (resources == null || !retirements.open() || replicas.containsKey(groupId)
                || retirements.withdrawing(groupId)) {
            throw new IllegalStateException("Replica host unavailable or already present");
        }
        replica.start(resources);
        try {
            dispatcher.add(replica);
            replicas.put(groupId, replica);
        } catch (RuntimeException failure) {
            // Preserve ownership even if the partially published Replica cannot
            // synchronously prove that its I/O has drained. The enclosing failed
            // assembly also receives the original error and can await retirement.
            retirements.reserve(replica).start();
            throw failure;
        }
    }

    /**
     * Withdraws peer admission and awaits retirement outside the roster monitor.
     */
    void unhost(GroupId groupId) {
        ReplicaRetirement retirement;
        synchronized (this) {
            ReplicaRuntime replica = replicas.get(groupId);
            retirement = retirements.withdraw(groupId, replica);
            if (retirement == null) {
                return;
            }
            if (replica != null) {
                replicas.remove(groupId);
                dispatcher.remove(replica);
            }
        }
        retirement.start();
        Retirement outcome = retirement.await();
        retirements.retired(retirement, outcome);
        if (outcome.failure() != null) {
            throw new IllegalStateException("Replica retirement reported failure", outcome.failure());
        }
    }

    /**
     * Retires an assembled Replica even if it was never published to peer routing.
     *
     * <p>The returned proof and failure are independent. The caller may release
     * State/log resources only when {@code drained} is true, and must still
     * propagate or aggregate a non-null failure. No roster monitor is held while
     * awaiting the accepted storage work.
     */
    Retirement retire(ReplicaRuntime replica) {
        ReplicaRetirement retirement = retirements.reserve(
                Objects.requireNonNull(replica, "replica"));
        retirement.start();
        Retirement outcome = retirement.await();
        retirements.retired(retirement, outcome);
        return outcome;
    }

    ReplicaRuntime require(GroupId groupId) {
        ReplicaRuntime replica = find(groupId);
        if (replica == null) {
            throw new IllegalArgumentException("UNKNOWN_GROUP: " + groupId);
        }
        return replica;
    }

    /**
     * Owns retirement identities and the single shutdown/drain state machine.
     */
    private static final class ReplicaRetirements {
        private enum State {
            OPEN,
            STOPPING,
            DRAINED,
            INCOMPLETE
        }

        private final Map<ReplicaRuntime, ReplicaRetirement> retiring = new IdentityHashMap<>();
        private final Map<GroupId, ReplicaRetirement> withdrawn = new LinkedHashMap<>();
        private State state = State.OPEN;

        synchronized boolean open() {
            return state == State.OPEN;
        }

        synchronized ReplicaRetirement reserve(ReplicaRuntime replica) {
            ReplicaRetirement retirement = retiring.get(replica);
            if (retirement == null) {
                retirement = new ReplicaRetirement(replica);
                retiring.put(replica, retirement);
                if (state != State.OPEN) {
                    state = State.INCOMPLETE;
                }
            }
            return retirement;
        }

        synchronized ReplicaRetirement withdraw(GroupId groupId, ReplicaRuntime replica) {
            if (replica == null) {
                return withdrawn.get(groupId);
            }
            ReplicaRetirement retirement = reserve(replica);
            withdrawn.put(groupId, retirement);
            return retirement;
        }

        synchronized boolean withdrawing(GroupId groupId) {
            return withdrawn.containsKey(groupId);
        }

        synchronized List<ReplicaRetirement> beginStop(Iterable<ReplicaRuntime> replicas) {
            state = State.STOPPING;
            for (ReplicaRuntime replica : replicas) {
                reserve(replica);
            }
            return new ArrayList<>(retiring.values());
        }

        synchronized void retired(ReplicaRetirement retirement, Retirement outcome) {
            if (state == State.OPEN && outcome.drained()) {
                retiring.remove(retirement.replica, retirement);
                withdrawn.values().removeIf(value -> value == retirement);
            }
        }

        synchronized void finishStop() {
            state = retiring.values().stream().allMatch(ReplicaRetirement::drained)
                    ? State.DRAINED : State.INCOMPLETE;
        }

        synchronized boolean drained() {
            return state == State.DRAINED;
        }
    }

    /**
     * Starts one stop request and publishes a non-cancellable local drain result.
     *
     * <p>The original stage may complete exceptionally after I/O exits. Its
     * cancellation, or failure before a stage is returned, is not drain evidence.
     */
    private static final class ReplicaRetirement {
        private final ReplicaRuntime replica;
        private final CompletableFuture<Retirement> outcome = new CompletableFuture<>();
        private boolean started;

        private ReplicaRetirement(ReplicaRuntime replica) {
            this.replica = replica;
        }

        synchronized void start() {
            if (started) {
                return;
            }
            started = true;
            try {
                var completion = Objects.requireNonNull(replica.stopAndDrain(), "Replica drain stage");
                completion.whenComplete((ignored, failure) -> {
                    Throwable cause = unwrap(failure);
                    outcome.complete(new Retirement(!(cause instanceof CancellationException), cause));
                });
            } catch (Throwable failure) {
                outcome.complete(new Retirement(false, failure));
            }
        }

        Retirement await() {
            return outcome.join();
        }

        boolean drained() {
            Retirement completed = outcome.getNow(null);
            return completed != null && completed.drained();
        }

        private static Throwable unwrap(Throwable failure) {
            Throwable cause = failure;
            while (cause instanceof CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            return cause;
        }
    }

    /**
     * Records actual I/O exit independently from its reported operation failure.
     */
    record Retirement(boolean drained, Throwable failure) {
    }
}
