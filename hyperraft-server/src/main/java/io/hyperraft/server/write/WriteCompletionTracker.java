package io.hyperraft.server.write;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.observability.metric.ClientObservation.Result;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

/**
 * Leader-local bounded write receipts, observed after the Apply Pipeline
 * advances.
 */
public final class WriteCompletionTracker {
    private final Map<GroupId, GroupWrites> groups;
    private final ApplyCoordinator apply;
    private final int maxPendingWrites;
    private final long timeoutNanos;
    private final WriteOutcomeSink outcomes;
    private final ClientObservation observation;
    private final IntFunction<QueueSlot> queueObservation;
    private volatile boolean accepting = true;

    public WriteCompletionTracker(
            Map<GroupId, ReplicaRuntime> replicas,
            ApplyCoordinator apply,
            int maxPendingWrites,
            Duration pendingTimeout,
            BiConsumer<Endpoint, WriteResponse> responses) {
        this(replicas, apply, maxPendingWrites, pendingTimeout, responses,
                ClientObservation.disabled());
    }

    public WriteCompletionTracker(
            Map<GroupId, ReplicaRuntime> replicas,
            ApplyCoordinator apply,
            int maxPendingWrites,
            Duration pendingTimeout,
            BiConsumer<Endpoint, WriteResponse> responses,
            ClientObservation observation) {
        this(replicas, apply, maxPendingWrites, pendingTimeout, responses,
                observation, capacity -> QueueSlot.DISABLED);
    }

    /**
     * Binds each Group's receipt queue to its node-aggregated observation slot.
     */
    public WriteCompletionTracker(
            Map<GroupId, ReplicaRuntime> replicas,
            ApplyCoordinator apply,
            int maxPendingWrites,
            Duration pendingTimeout,
            BiConsumer<Endpoint, WriteResponse> responses,
            ClientObservation observation,
            IntFunction<QueueSlot> queueObservation) {
        this.apply = Objects.requireNonNull(apply, "apply");
        Objects.requireNonNull(responses, "responses");
        Objects.requireNonNull(observation, "observation");
        this.observation = observation;
        outcomes = (endpoint, response, elapsed) -> {
            observation.completed(Operation.WRITE, result(response.status()), elapsed);
            responses.accept(endpoint, response);
        };
        if (maxPendingWrites < 1) {
            throw new IllegalArgumentException("maxPendingWrites");
        }
        timeoutNanos = pendingTimeout.toNanos();
        if (timeoutNanos <= 0) {
            throw new IllegalArgumentException("pendingTimeout");
        }
        this.maxPendingWrites = maxPendingWrites;
        this.queueObservation = Objects.requireNonNull(queueObservation, "queueObservation");
        Map<GroupId, GroupWrites> assembled = new ConcurrentHashMap<>();
        for (GroupId groupId : replicas.keySet()) {
            assembled.put(
                    groupId,
                    new GroupWrites(replicas.get(groupId), apply, maxPendingWrites,
                            timeoutNanos, queueObservation.apply(maxPendingWrites),
                            observation));
        }
        groups = assembled;
    }

    /**
     * Adds one recovered Replica before client admission opens for its Group.
     */
    public synchronized void register(GroupId groupId, ReplicaRuntime replica) {
        if (!accepting || groups.containsKey(groupId)) {
            throw new IllegalStateException("write Group already present or tracker stopped");
        }
        groups.put(groupId, new GroupWrites(replica, apply, maxPendingWrites,
                timeoutNanos, queueObservation.apply(maxPendingWrites), observation));
    }

    /**
     * Withdraws a Group after all accepted receipts have completed.
     */
    public synchronized void unregister(GroupId groupId) {
        GroupWrites group = groups.get(groupId);
        if (group != null) {
            if (group.size() != 0) {
                throw new IllegalStateException("accepted Group writes still pending");
            }
            groups.remove(groupId);
            group.close();
        }
    }

    public synchronized void accept(WriteRequest request) {
        if (!accepting) {
            reply(request, WriteStatus.SERVER_STOPPED);
            return;
        }
        GroupWrites group = groups.get(request.groupId());
        if (group == null) {
            reply(request, WriteStatus.UNKNOWN_GROUP);
            return;
        }
        group.accept(request, outcomes);
    }

    /**
     * Called by the server RPC poller, never by a Raft or State stripe.
     */
    public synchronized void tick() {
        long now = System.nanoTime();
        for (var entry : groups.entrySet()) {
            entry.getValue().poll(entry.getKey(), now, outcomes);
        }
    }

    public synchronized void stop() {
        accepting = false;
        groups.values().forEach(group -> {
            group.stop(outcomes);
            group.close();
        });
    }

    public synchronized int pending(GroupId groupId) {
        GroupWrites group = groups.get(groupId);
        return group == null ? 0 : group.size();
    }

    private void reply(WriteRequest request, WriteStatus status) {
        outcomes.accept(request.replyEndpoint(),
                WriteResponse.failure(request.requestId(), status, null), 0);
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
