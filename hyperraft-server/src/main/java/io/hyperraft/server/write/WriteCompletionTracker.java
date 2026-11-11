package io.hyperraft.server.write;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.observability.metric.ClientObservation.Result;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

/**
 * Routes Leader-local write receipts to a fixed number of bounded result owners.
 *
 * <p>Admission and completion share only the selected stripe's monitor. A single
 * managed pool hosts those stripes; no worker belongs to an individual Group.
 * State and protocol owners signal results without invoking client continuations.
 */
public final class WriteCompletionTracker {
    private enum Lifecycle {
        NEW,
        RUNNING,
        STOPPING,
        STOPPED
    }

    private final List<WriteResultStripe> stripes;
    private final Semaphore groupSlots;
    private final ApplyCoordinator apply;
    private final int maxPendingWrites;
    private final long timeoutNanos;
    private final WriteOutcomeSink outcomes;
    private final ClientObservation observation;
    private final IntFunction<QueueSlot> queueObservation;
    private volatile Lifecycle lifecycle = Lifecycle.NEW;
    private ManagedExecutor workers;

    public WriteCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
                                  ApplyCoordinator apply, int maxPendingWrites,
                                  Duration pendingTimeout,
                                  BiConsumer<Endpoint, WriteResponse> responses) {
        this(replicas, apply, maxPendingWrites, pendingTimeout, responses,
                ClientObservation.disabled());
    }

    public WriteCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
                                  ApplyCoordinator apply, int maxPendingWrites,
                                  Duration pendingTimeout,
                                  BiConsumer<Endpoint, WriteResponse> responses,
                                  ClientObservation observation) {
        this(replicas, apply, maxPendingWrites, pendingTimeout, responses,
                observation, capacity -> QueueSlot.DISABLED);
    }

    /**
     * Preserves the single-stripe constructor for existing embedded callers.
     */
    public WriteCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
                                  ApplyCoordinator apply, int maxPendingWrites,
                                  Duration pendingTimeout,
                                  BiConsumer<Endpoint, WriteResponse> responses,
                                  ClientObservation observation,
                                  IntFunction<QueueSlot> queueObservation) {
        this(replicas, apply, maxPendingWrites, pendingTimeout, responses,
                observation, queueObservation, 1, Math.max(1024, replicas.size()));
    }

    /**
     * Binds result partitioning and Group capacity to the existing Server limits.
     *
     * <p>The composition root supplies the State stripe count and hosted-Group
     * bound. These values do not create per-Group workers or change response
     * eligibility, wire fields, or persistence semantics.
     */
    public WriteCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
                                  ApplyCoordinator apply, int maxPendingWrites,
                                  Duration pendingTimeout,
                                  BiConsumer<Endpoint, WriteResponse> responses,
                                  ClientObservation observation,
                                  IntFunction<QueueSlot> queueObservation,
                                  int stripeCount, int maxHostedGroups) {
        this.apply = Objects.requireNonNull(apply, "apply");
        Objects.requireNonNull(replicas, "replicas");
        Objects.requireNonNull(responses, "responses");
        this.observation = Objects.requireNonNull(observation, "observation");
        this.queueObservation = Objects.requireNonNull(queueObservation, "queueObservation");
        timeoutNanos = Objects.requireNonNull(pendingTimeout, "pendingTimeout").toNanos();
        if (maxPendingWrites < 1 || timeoutNanos <= 0 || stripeCount < 1
                || maxHostedGroups < Math.max(1, replicas.size())) {
            throw new IllegalArgumentException("write completion limits");
        }
        this.maxPendingWrites = maxPendingWrites;
        result(WriteStatus.SUCCESS);
        outcomes = (endpoint, response, elapsed) -> {
            observation.completed(Operation.WRITE, result(response.status()), elapsed);
            responses.accept(endpoint, response);
        };
        groupSlots = new Semaphore(maxHostedGroups);
        var assembled = new ArrayList<WriteResultStripe>(stripeCount);
        for (int index = 0; index < stripeCount; index++) {
            assembled.add(new WriteResultStripe(maxHostedGroups, this::accepting));
        }
        stripes = List.copyOf(assembled);
        try {
            replicas.forEach(this::register);
        } catch (RuntimeException failure) {
            stop();
            throw failure;
        }
    }

    /**
     * Adds one recovered Replica before its client route becomes visible.
     */
    public synchronized void register(GroupId groupId, ReplicaRuntime replica) {
        if (!accepting() || !groupSlots.tryAcquire()) {
            throw new IllegalStateException("write tracker stopped or Group capacity exhausted");
        }
        try {
            stripe(groupId).register(groupId, Objects.requireNonNull(replica, "replica"),
                    apply, maxPendingWrites, timeoutNanos, observation, queueObservation);
        } catch (RuntimeException failure) {
            groupSlots.release();
            throw failure;
        }
    }

    /**
     * Closes Group admission before a lifecycle owner checks pending receipts.
     *
     * <p>This fences a request which observed its route immediately before the
     * route was withdrawn. Previously accepted writes retain their original term
     * and completion semantics.
     */
    public void unhost(GroupId groupId) {
        stripe(groupId).unhost(groupId);
    }

    /**
     * Removes a Group only after its accepted receipts have retired.
     */
    public synchronized void unregister(GroupId groupId) {
        if (stripe(groupId).unregister(groupId)) {
            groupSlots.release();
        }
    }

    public void accept(WriteRequest request) {
        stripe(request.groupId()).accept(request, outcomes, -1, timeoutNanos);
    }

    /**
     * Starts the fixed result workers before client admission opens.
     */
    public void start() {
        RuntimeException startupFailure = null;
        synchronized (this) {
            if (lifecycle != Lifecycle.NEW) {
                throw new IllegalStateException("write tracker already started or stopped");
            }
            workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                    "hyperraft-write-results", stripes.size(), stripes.size(), ShutdownPolicy.DRAIN));
            lifecycle = Lifecycle.RUNNING;
            try {
                for (WriteResultStripe stripe : stripes) {
                    stripe.start(workers.executor());
                }
            } catch (RuntimeException failure) {
                startupFailure = failure;
            }
        }
        if (startupFailure != null) {
            // Retire accepted work and join started loops outside the lifecycle
            // monitor, including when only some stripe submissions succeeded.
            stop();
            throw startupFailure;
        }
    }

    /**
     * Submits an embedded write through the same receipt and result dispatcher.
     *
     * <p>The original term fence and deadline budget remain owned by the receipt;
     * no RPC is sent and a completed append alone cannot complete this future.
     */
    public CompletableFuture<WriteResponse> submit(
            WriteRequest request, long expectedTerm, Duration timeout) {
        if (expectedTerm < 0 || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("embedded write term or timeout");
        }
        var result = new CompletableFuture<WriteResponse>();
        stripe(request.groupId()).accept(request, (endpoint, response, elapsed) -> {
            observation.completed(Operation.WRITE, result(response.status()), elapsed);
            result.complete(response);
        }, expectedTerm, timeout.toNanos());
        return result;
    }

    /**
     * Consumes signaled or expired work for compatibility with manual owners.
     * No pending commit or Apply progress is polled.
     */
    public void tick() {
        stripes.forEach(WriteResultStripe::tick);
    }

    /**
     * Stops all admissions before retiring receipts and closing the shared pool.
     * User callbacks run outside lifecycle and stripe monitors.
     */
    public void stop() {
        ManagedExecutor owned;
        synchronized (this) {
            if (!accepting()) {
                return;
            }
            lifecycle = Lifecycle.STOPPING;
            owned = workers;
        }
        stripes.forEach(WriteResultStripe::stopAdmission);
        var deliveries = new ArrayList<Runnable>();
        stripes.forEach(stripe -> stripe.retire(deliveries));
        try {
            WriteResultStripe.deliver(deliveries);
        } finally {
            stripes.forEach(WriteResultStripe::closeDispatch);
            if (owned != null) {
                owned.close();
            }
            lifecycle = Lifecycle.STOPPED;
        }
    }

    public int pending(GroupId groupId) {
        return stripe(groupId).pending(groupId);
    }

    private boolean accepting() {
        Lifecycle state = lifecycle;
        return state == Lifecycle.NEW || state == Lifecycle.RUNNING;
    }

    private WriteResultStripe stripe(GroupId groupId) {
        return stripes.get(Math.floorMod(groupId.hashCode(), stripes.size()));
    }

    private static Result result(WriteStatus status) {
        return switch (status) {
            case SUCCESS -> Result.SUCCESS;
            case NOT_LEADER -> Result.NOT_LEADER;
            case BACKPRESSURE -> Result.BACKPRESSURE;
            case UNKNOWN_OUTCOME -> Result.UNKNOWN_OUTCOME;
            default -> Result.FAILURE;
        };
    }
}
