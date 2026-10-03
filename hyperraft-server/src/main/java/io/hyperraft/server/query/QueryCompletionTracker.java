package io.hyperraft.server.query;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import io.hyperraft.transport.rpc.QueryStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Bounded Query process list, barrier wait, and State-stripe completion. */
public final class QueryCompletionTracker {
    private static final Logger LOG = Logger.getLogger(QueryCompletionTracker.class.getName());
    private final Map<GroupId, GroupReads> groups;
    private final Map<GroupId, ReplicaRuntime> replicas;
    private final Map<GroupId, StateMachine> machines;
    private final ApplyCoordinator apply;
    private final QueryCodec codec;
    private final ReadSettings settings;
    private final BiConsumer<Endpoint, QueryResponse> responses;
    private volatile boolean accepting = true;

    public QueryCompletionTracker(Map<GroupId, ReplicaRuntime> replicas,
                                  Map<GroupId, StateMachine> machines,
                                  ApplyCoordinator apply, QueryCodec codec,
                                  ReadSettings settings,
                                  BiConsumer<Endpoint, QueryResponse> responses) {
        this.replicas = Map.copyOf(replicas);
        this.machines = Map.copyOf(machines);
        this.apply = Objects.requireNonNull(apply, "apply");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.responses = Objects.requireNonNull(responses, "responses");
        Map<GroupId, GroupReads> assembled = new HashMap<>();
        for (GroupId groupId : machines.keySet()) {
            assembled.put(groupId, new GroupReads());
        }
        groups = Map.copyOf(assembled);
    }

    /** Called only by the Client RPC poller; business payload remains opaque. */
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
        if (group.pending.size() >= settings.maxPendingReadsPerGroup()) {
            group.backpressure.incrementAndGet();
            reply(request, QueryStatus.BACKPRESSURE, leader.leaderId());
            return;
        }
        long now = System.nanoTime();
        long budget = Math.min(request.timeoutNanos(), settings.pendingTimeout().toNanos());
        long deadline = now + budget < now ? Long.MAX_VALUE : now + budget;
        PendingQuery pending = new PendingQuery(request, leader.currentTerm(), now, deadline);
        group.pending.add(pending);
        if (request.consistency() == ReadConsistency.LOCAL) {
            group.local.incrementAndGet();
            startExecution(group, pending);
        } else {
            group.linearizable.incrementAndGet();
            pending.stage = "WAITING_READ_INDEX";
            pending.index = replica.readIndex(deadline);
        }
    }

    /** Polls without blocking Aeron, Replica, or State execution. */
    public synchronized void tick() {
        if (!accepting) return;
        long now = System.nanoTime();
        for (var item : groups.entrySet()) {
            GroupId groupId = item.getKey();
            GroupReads group = item.getValue();
            if (group.pending.isEmpty()) continue;
            ReplicaView replica = replicas.get(groupId).view();
            ApplyView state = apply.view(groupId);
            for (int i = 0; i < group.pending.size();) {
                PendingQuery pending = group.pending.get(i);
                if (pending.responded) {
                    if (pending.executionRunning) i++;
                    else group.pending.remove(i);
                    continue;
                }
                QueryResponse outcome = outcome(group, pending, replica, state, now);
                if (outcome == null) {
                    i++;
                } else {
                    if (pending.index != null && !pending.index.isDone()) pending.index.cancel(false);
                    if (pending.execution != null && !pending.execution.isDone()) {
                        interruptExecution(pending);
                        pending.execution.cancel(false);
                    }
                    if (outcome.status() == QueryStatus.SUCCESS) group.success.incrementAndGet();
                    else group.failure.incrementAndGet();
                    responses.accept(pending.request.replyEndpoint(), outcome);
                    if (pending.executionRunning) {
                        pending.responded = true;
                        i++;
                    } else {
                        group.pending.remove(i);
                    }
                }
            }
        }
    }

    private QueryResponse outcome(GroupReads group, PendingQuery pending,
                                  ReplicaView replica, ApplyView state, long now) {
        QueryRequest request = pending.request;
        if (now >= pending.deadlineNanos) {
            group.timeout.incrementAndGet();
            return QueryResponse.failure(request.requestId(), QueryStatus.TIMEOUT,
                    replica.leaderId());
        }
        if (!replica.running()) {
            return QueryResponse.failure(request.requestId(), QueryStatus.SERVER_STOPPED,
                    replica.leaderId());
        }
        if (state.status() != ApplyStatus.RUNNING) {
            return QueryResponse.failure(request.requestId(), QueryStatus.APPLY_FAILED,
                    replica.leaderId());
        }
        if (request.consistency() == ReadConsistency.LINEARIZABLE
                && (replica.role() != ReplicaRole.LEADER
                || replica.currentTerm() != pending.term)) {
            group.invalidated.incrementAndGet();
            return QueryResponse.failure(request.requestId(), QueryStatus.LEADERSHIP_CHANGED,
                    replica.leaderId());
        }
        if (pending.index != null && pending.barrier == 0 && pending.index.isDone()) {
            try {
                pending.barrier = pending.index.join();
                pending.stage = "WAITING_APPLY";
            } catch (CompletionException failure) {
                return QueryResponse.failure(request.requestId(),
                        indexFailure(failure.getCause()), replica.leaderId());
            }
        }
        if (request.consistency() == ReadConsistency.LINEARIZABLE
                && pending.execution == null && pending.barrier > 0) {
            if (state.appliedIndex() >= pending.barrier) {
                startExecution(group, pending);
            } else if (!pending.barrierWaitRecorded) {
                pending.barrierWaitRecorded = true;
                group.barrierWait.incrementAndGet();
            }
        }
        if (pending.execution == null || !pending.execution.isDone()) return null;
        try {
            return new QueryResponse(request.requestId(), QueryStatus.SUCCESS,
                    replica.leaderId(), pending.execution.join());
        } catch (CompletionException failure) {
            Throwable cause = failure.getCause();
            QueryStatus status = cause instanceof QueryExecutionFailure query
                    ? query.status : stateFailure(cause);
            return QueryResponse.failure(request.requestId(), status, replica.leaderId());
        }
    }

    private void startExecution(GroupReads group, PendingQuery pending) {
        pending.stage = "QUEUED";
        pending.execution = apply.query(pending.request.groupId(),
                () -> execute(group, pending), pending.deadlineNanos);
    }

    private byte[] execute(GroupReads group, PendingQuery pending) {
        pending.executionRunning = true;
        try {
            return executeRunning(group, pending);
        } finally {
            pending.executionRunning = false;
        }
    }

    private byte[] executeRunning(GroupReads group, PendingQuery pending) {
        if (System.nanoTime() >= pending.deadlineNanos) {
            throw new QueryExecutionFailure(QueryStatus.TIMEOUT, null);
        }
        pending.stage = "EXECUTING";
        Query<?> query;
        try {
            query = codec.decodeQuery(pending.request.queryPayload());
            pending.queryType = query.getClass().getName();
        } catch (RuntimeException failure) {
            throw new QueryExecutionFailure(QueryStatus.INVALID_REQUEST, failure);
        }
        long started = System.nanoTime();
        Object value;
        synchronized (pending) {
            if (pending.interruptRequested) {
                throw new QueryExecutionFailure(QueryStatus.TIMEOUT, null);
            }
            pending.executionThread = Thread.currentThread();
        }
        try {
            value = machines.get(pending.request.groupId()).query(query);
        } catch (RuntimeException failure) {
            LOG.log(Level.WARNING, "Query failed groupId=" + pending.request.groupId().value()
                    + " requestId=" + pending.request.requestId()
                    + " queryType=" + pending.queryType, failure);
            throw new QueryExecutionFailure(QueryStatus.QUERY_FAILED, failure);
        } finally {
            synchronized (pending) {
                pending.executionThread = null;
                if (pending.interruptRequested) Thread.interrupted();
            }
            long elapsed = System.nanoTime() - started;
            if (elapsed >= settings.slowQueryThreshold().toNanos()) {
                group.slow.incrementAndGet();
                LOG.warning("Slow Query groupId=" + pending.request.groupId().value()
                        + " requestId=" + pending.request.requestId()
                        + " queryType=" + pending.queryType
                        + " elapsedNanos=" + elapsed);
            }
        }
        try {
            if (pending.interruptRequested || System.nanoTime() >= pending.deadlineNanos) {
                throw new QueryExecutionFailure(QueryStatus.TIMEOUT, null);
            }
            pending.stage = "ENCODING";
            byte[] encoded = codec.encodeResult(query, value);
            if (encoded == null || encoded.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
                throw new QueryExecutionFailure(QueryStatus.RESULT_TOO_LARGE, null);
            }
            return encoded;
        } catch (QueryExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new QueryExecutionFailure(QueryStatus.RESULT_ENCODE_FAILED, failure);
        }
    }

    private static QueryStatus indexFailure(Throwable cause) {
        return switch (String.valueOf(cause.getMessage())) {
            case "NOT_LEADER" -> QueryStatus.NOT_LEADER;
            case "LEADERSHIP_CHANGED" -> QueryStatus.LEADERSHIP_CHANGED;
            case "BACKPRESSURE" -> QueryStatus.BACKPRESSURE;
            case "SERVER_STOPPED" -> QueryStatus.SERVER_STOPPED;
            default -> QueryStatus.TIMEOUT;
        };
    }

    private static QueryStatus stateFailure(Throwable cause) {
        if (cause instanceof RejectedExecutionException) return QueryStatus.BACKPRESSURE;
        return switch (String.valueOf(cause.getMessage())) {
            case "APPLY_FAILED" -> QueryStatus.APPLY_FAILED;
            case "SERVER_STOPPED" -> QueryStatus.SERVER_STOPPED;
            case "TIMEOUT" -> QueryStatus.TIMEOUT;
            default -> QueryStatus.QUERY_FAILED;
        };
    }

    public synchronized void stop() {
        accepting = false;
        for (GroupReads group : groups.values()) {
            for (PendingQuery pending : group.pending) {
                if (pending.index != null) pending.index.cancel(false);
                if (pending.execution != null) {
                    interruptExecution(pending);
                    pending.execution.cancel(false);
                }
                if (!pending.responded) {
                    group.failure.incrementAndGet();
                    reply(pending.request, QueryStatus.SERVER_STOPPED, null);
                }
            }
            group.pending.clear();
        }
    }

    public synchronized List<QueryProcessView> processList(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        if (group == null) return List.of();
        long now = System.nanoTime();
        return group.pending.stream().map(read -> new QueryProcessView(groupId,
                read.request.requestId(), read.request.consistency(), read.stage,
                read.queryType, now - read.startedNanos)).toList();
    }

    public synchronized int pending(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.pending.size();
    }

    public long slowQueries(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.slow.get();
    }

    public long successes(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.success.get();
    }

    public long failures(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.failure.get();
    }

    public long localReads(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.local.get();
    }

    public long linearizableReads(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.linearizable.get();
    }

    public long timeouts(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.timeout.get();
    }

    public long backpressured(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.backpressure.get();
    }

    public long leadershipInvalidations(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.invalidated.get();
    }

    public long barrierWaits(GroupId groupId) {
        GroupReads group = groups.get(groupId);
        return group == null ? 0 : group.barrierWait.get();
    }

    private void reply(QueryRequest request, QueryStatus status, NodeId leaderHint) {
        responses.accept(request.replyEndpoint(),
                QueryResponse.failure(request.requestId(), status, leaderHint));
    }

    private static void interruptExecution(PendingQuery pending) {
        synchronized (pending) {
            pending.interruptRequested = true;
            pending.stage = "INTERRUPT_REQUESTED";
            if (pending.executionThread != null) pending.executionThread.interrupt();
        }
    }

    private static final class GroupReads {
        private final List<PendingQuery> pending = new ArrayList<>();
        private final AtomicLong success = new AtomicLong();
        private final AtomicLong failure = new AtomicLong();
        private final AtomicLong local = new AtomicLong();
        private final AtomicLong linearizable = new AtomicLong();
        private final AtomicLong slow = new AtomicLong();
        private final AtomicLong timeout = new AtomicLong();
        private final AtomicLong backpressure = new AtomicLong();
        private final AtomicLong invalidated = new AtomicLong();
        private final AtomicLong barrierWait = new AtomicLong();
    }

    private static final class PendingQuery {
        private final QueryRequest request;
        private final long term;
        private final long startedNanos;
        private final long deadlineNanos;
        private volatile String stage;
        private volatile String queryType = "undecoded";
        private volatile CompletableFuture<Long> index;
        private volatile CompletableFuture<byte[]> execution;
        private volatile boolean executionRunning;
        private boolean responded;
        private Thread executionThread;
        private volatile boolean interruptRequested;
        private long barrier;
        private boolean barrierWaitRecorded;

        private PendingQuery(QueryRequest request, long term, long startedNanos,
                             long deadlineNanos) {
            this.request = request;
            this.term = term;
            this.startedNanos = startedNanos;
            this.deadlineNanos = deadlineNanos;
        }
    }

    private static final class QueryExecutionFailure extends RuntimeException {
        private final QueryStatus status;

        private QueryExecutionFailure(QueryStatus status, Throwable cause) {
            super(status.name(), cause);
            this.status = status;
        }
    }
}
