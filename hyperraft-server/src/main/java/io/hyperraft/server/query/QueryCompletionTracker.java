package io.hyperraft.server.query;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ClientObservation.Operation;
import io.hyperraft.observability.metric.ClientObservation.Result;
import io.hyperraft.observability.metric.StateQueryObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ReadIndexObservation;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

/**
 * Bounded Query process list, barrier wait, and State-stripe completion.
 */
public final class QueryCompletionTracker {
    private final Map<GroupId, GroupReads> groups;
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final ApplyCoordinator apply;
    private final QueryCodec codec;
    private final ReadSettings settings;
    private final BiConsumer<Endpoint, QueryResponse> responses;
    private final ClientObservation observation;
    private final StateQueryObservation stateQueries;
    private final ReadIndexObservation readObservation;
    private final IntFunction<QueueSlot> queueObservation;
    private volatile boolean accepting = true;

    public QueryCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply, QueryCodec codec,
            ReadSettings settings,
            BiConsumer<Endpoint, QueryResponse> responses) {
        this(replicas, machines, apply, codec, settings, responses,
                ClientObservation.disabled(), StateQueryObservation.disabled());
    }

    public QueryCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply, QueryCodec codec,
            ReadSettings settings,
            BiConsumer<Endpoint, QueryResponse> responses,
            ClientObservation observation,
            StateQueryObservation stateQueries) {
        this(replicas, machines, apply, codec, settings, responses, observation,
                stateQueries, ReadIndexObservation.disabled(),
                capacity -> QueueSlot.DISABLED);
    }

    /**
     * Binds each typed Group's query list to its bounded observation slot.
     */
    public QueryCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply, QueryCodec codec,
            ReadSettings settings,
            BiConsumer<Endpoint, QueryResponse> responses,
            ClientObservation observation,
            StateQueryObservation stateQueries,
            ReadIndexObservation readObservation,
            IntFunction<QueueSlot> queueObservation) {
        this.replicas = new ConcurrentHashMap<>(replicas);
        this.apply = Objects.requireNonNull(apply, "apply");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.responses = Objects.requireNonNull(responses, "responses");
        this.observation = Objects.requireNonNull(observation, "observation");
        this.stateQueries = Objects.requireNonNull(stateQueries, "stateQueries");
        this.readObservation = Objects.requireNonNull(readObservation, "readObservation");
        this.queueObservation = Objects.requireNonNull(queueObservation, "queueObservation");
        Map<GroupId, GroupReads> assembled = new ConcurrentHashMap<>();
        for (GroupId groupId : machines.keySet()) {
            GroupReads group = new GroupReads(settings.maxPendingReadsPerGroup(),
                    machines.get(groupId), codec, settings.slowQueryThreshold().toNanos(),
                    stateQueries, queueObservation.apply(settings.maxPendingReadsPerGroup()),
                    observation);
            assembled.put(groupId, group);
        }
        groups = assembled;
    }

    /**
     * Adds one recovered typed Group before its route is published.
     */
    public synchronized void register(GroupId groupId, ReplicaRuntime replica,
                                      StateMachine machine) {
        if (!accepting || groups.containsKey(groupId)) {
            throw new IllegalStateException("query Group already present or tracker stopped");
        }
        GroupReads group = new GroupReads(settings.maxPendingReadsPerGroup(),
                Objects.requireNonNull(machine, "StateMachine"), codec,
                settings.slowQueryThreshold().toNanos(), stateQueries,
                queueObservation.apply(settings.maxPendingReadsPerGroup()), observation);
        replicas.put(groupId, Objects.requireNonNull(replica, "ReplicaRuntime"));
        groups.put(groupId, group);
    }

    /**
     * Withdraws a Group after its admitted Queries have drained.
     */
    public synchronized void unregister(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        if (group != null) {
            if (group.pending.size() != 0) {
                throw new IllegalStateException("accepted Group Queries still pending");
            }
            groups.remove(groupId);
            replicas.remove(groupId);
            group.close();
        }
    }

    /**
     * Called only by the Client RPC poller; business payload remains opaque.
     */
    public synchronized void accept(QueryRequest request) {
        if (!accepting) {
            reply(request, QueryStatus.SERVER_STOPPED, null);
            return;
        }
        GroupReads group = groups.get(request.groupId());
        ReplicaRuntime replica = replicas.get(request.groupId());
        if (group == null || replica == null) {
            reply(request, QueryStatus.UNKNOWN_GROUP, null);
            return;
        }
        ReplicaView leader = replica.view();
        if (!leader.running()) {
            reply(request, QueryStatus.SERVER_STOPPED, leader.leaderId());
            return;
        }
        if (request.consistency() == ReadConsistency.LINEARIZABLE
                && leader.role() != ReplicaRole.LEADER) {
            reply(request, QueryStatus.NOT_LEADER, leader.leaderId());
            return;
        }
        if (apply.view(request.groupId()).status() != ApplyStatus.RUNNING) {
            reply(request, QueryStatus.APPLY_FAILED, leader.leaderId());
            return;
        }
        boolean admitted = group.pending.admit(() -> new QueryProcess(request, replica,
                apply, group.invocation, settings.pendingTimeout().toNanos(),
                readObservation));
        if (!admitted) {
            reply(request, QueryStatus.BACKPRESSURE, leader.leaderId());
        }
    }

    /**
     * Polls without blocking Aeron, Replica, or State execution.
     */
    public synchronized void tick() {
        if (!accepting) {
            return;
        }
        long now = System.nanoTime();
        for (var entry : groups.entrySet()) {
            GroupReads group = entry.getValue();
            group.pending.poll(replicas.get(entry.getKey()).view(), apply.view(entry.getKey()),
                    now, (process, response) -> respond(process, response));
        }
    }

    private void respond(QueryProcess process, QueryResponse response) {
        observation.completed(operation(process.request()), result(response.status()),
                process.elapsed(System.nanoTime()));
        responses.accept(process.request().replyEndpoint(), response);
    }

    public synchronized void stop() {
        accepting = false;
        for (GroupReads group : groups.values()) {
            group.pending.stop(this::respond);
            group.close();
        }
    }

    public synchronized List<QueryProcessView> processList(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? List.of() : group.pending.view(System.nanoTime());
    }

    public synchronized int pending(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.pending.size();
    }

    private void reply(QueryRequest request, QueryStatus status, NodeId leaderHint) {
        observation.completed(operation(request), result(status), 0);
        responses.accept(request.replyEndpoint(),
                QueryResponse.failure(request.requestId(), status, leaderHint));
    }

    private static Operation operation(QueryRequest request) {
        return request.consistency() == ReadConsistency.LOCAL
                ? Operation.QUERY_LOCAL : Operation.QUERY_LINEARIZABLE;
    }

    private static Result result(QueryStatus status) {
        return switch (status) {
            case SUCCESS -> Result.SUCCESS;
            case NOT_LEADER, LEADERSHIP_CHANGED -> Result.NOT_LEADER;
            case BACKPRESSURE -> Result.BACKPRESSURE;
            case TIMEOUT -> Result.TIMEOUT;
            default -> Result.FAILURE;
        };
    }

    private static final class GroupReads implements AutoCloseable {
        private final QueryProcesses pending;
        private final QueryInvocation invocation;

        private GroupReads(int capacity, StateMachine machine, QueryCodec codec,
                long slowThresholdNanos, StateQueryObservation observation,
                QueueSlot queueObservation, ClientObservation clients) {
            pending = new QueryProcesses(capacity, queueObservation, clients);
            invocation = new QueryInvocation(machine, codec, slowThresholdNanos,
                    observation);
        }

        @Override
        public void close() {
            pending.close();
        }
    }
}
