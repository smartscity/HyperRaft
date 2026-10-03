package io.hyperraft.client;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.command.WriteResult;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import io.hyperraft.transport.rpc.WriteStatus;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Asynchronous typed write Client with bounded in-flight requests. */
public final class HyperRaftClient implements AutoCloseable {
    private final ClusterId clusterId;
    private final CommandCodec codec;
    private final QueryCodec queryCodec;
    private final Duration defaultTimeout;
    private final ClientRouter router;
    private final AeronWriteClient transport;
    private final ClientResources resources;
    private final Semaphore inflight;
    private final Semaphore readInflight;
    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private final Map<Long, PendingQuery<?>> pendingQueries = new ConcurrentHashMap<>();
    private final AtomicLong requestIds = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean dropNextResponseForTesting = new AtomicBoolean();
    private final AtomicBoolean dropNextQueryResponseForTesting = new AtomicBoolean();

    private HyperRaftClient(Builder builder) {
        clusterId = Objects.requireNonNull(builder.clusterId, "clusterId");
        codec = Objects.requireNonNull(builder.codec, "commandCodec");
        queryCodec = Objects.requireNonNull(builder.queryCodec, "queryCodec");
        defaultTimeout = Objects.requireNonNull(builder.timeout, "timeout");
        if (defaultTimeout.isZero() || defaultTimeout.isNegative()
                || builder.maxInflightRequests < 1 || builder.maxPendingReadsPerClient < 1) {
            throw new IllegalArgumentException("invalid Client limits");
        }
        AeronTransportConfig config = Objects.requireNonNull(builder.transport, "transport");
        Registry registry = Objects.requireNonNull(builder.discovery, "discovery").registry();
        Set<NodeId> members = registry.clusterNodes().get(clusterId);
        if (members == null || members.isEmpty()) {
            throw new IllegalArgumentException("Cluster has no bootstrap Nodes");
        }
        List<NodeId> bootstrap = builder.bootstrapNodes == null
                ? members.stream().sorted((a, b) -> a.value().compareTo(b.value())).toList()
                : List.copyOf(builder.bootstrapNodes);
        if (bootstrap.isEmpty() || !members.containsAll(bootstrap)) {
            throw new IllegalArgumentException("bootstrap Nodes must belong to Cluster");
        }
        for (NodeId nodeId : bootstrap) {
            if (!config.provider().equals(registry.transportProviders().get(nodeId))) {
                throw new IllegalArgumentException("bootstrap transport provider mismatch");
            }
        }
        router = new ClientRouter(registry, bootstrap, members,
                Math.max(16, builder.maxInflightRequests));
        inflight = new Semaphore(builder.maxInflightRequests);
        readInflight = new Semaphore(builder.maxPendingReadsPerClient);
        Endpoint reply = builder.replyEndpoint == null
                ? new Endpoint("127.0.0.1", freeUdpPort()) : builder.replyEndpoint;
        transport = new AeronWriteClient(reply, config);
        resources = new ClientResources();
        try {
            transport.start(this::onResponse, this::onQueryResponse,
                    this::expireRequests,
                    this::transportFailed, resources.executor());
        } catch (RuntimeException exception) {
            transport.close();
            resources.close();
            throw exception;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public CompletionStage<WriteResult> execute(GroupId groupId, Command command) {
        return execute(groupId, command, defaultTimeout);
    }

    public CompletionStage<WriteResult> execute(GroupId groupId, Command command,
                                                Duration timeout) {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("timeout"));
        }
        long deadlineNanos;
        try {
            deadlineNanos = Math.addExact(System.nanoTime(), timeout.toNanos());
        } catch (ArithmeticException failure) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("timeout is too large", failure));
        }
        if (closed.get()) {
            return CompletableFuture.failedFuture(new WriteFailure(WriteStatus.SERVER_STOPPED));
        }
        if (!inflight.tryAcquire()) {
            return CompletableFuture.failedFuture(new WriteFailure(WriteStatus.BACKPRESSURE));
        }
        byte[] payload;
        try {
            payload = codec.encode(command);
            if (payload == null || payload.length > WriteRpcCodec.MAX_COMMAND_BYTES) {
                throw new IllegalArgumentException("Command payload exceeds 32 KiB");
            }
        } catch (Throwable failure) {
            inflight.release();
            return CompletableFuture.failedFuture(failure);
        }
        if (closed.get()) {
            inflight.release();
            return CompletableFuture.failedFuture(new WriteFailure(WriteStatus.SERVER_STOPPED));
        }
        Pending write = new Pending(requestIds.incrementAndGet(), groupId, payload,
                deadlineNanos);
        pending.put(write.requestId, write);
        attempt(write);
        return write.result;
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query) {
        return query(groupId, query, ReadConsistency.LINEARIZABLE, defaultTimeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query,
                                        ReadConsistency consistency) {
        return query(groupId, query, consistency, defaultTimeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query,
                                        ReadConsistency consistency, Duration timeout) {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(consistency, "consistency");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("timeout"));
        }
        long deadlineNanos;
        try {
            deadlineNanos = Math.addExact(System.nanoTime(), timeout.toNanos());
        } catch (ArithmeticException failure) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("timeout is too large", failure));
        }
        if (closed.get()) {
            return CompletableFuture.failedFuture(new QueryFailure(QueryStatus.SERVER_STOPPED));
        }
        if (!readInflight.tryAcquire()) {
            return CompletableFuture.failedFuture(new QueryFailure(QueryStatus.BACKPRESSURE));
        }
        byte[] payload;
        try {
            payload = queryCodec.encodeQuery(query);
            if (payload == null || payload.length > QueryRpcCodec.MAX_PAYLOAD_BYTES) {
                throw new IllegalArgumentException("Query payload exceeds 32 KiB");
            }
        } catch (Throwable failure) {
            readInflight.release();
            return CompletableFuture.failedFuture(failure);
        }
        if (closed.get()) {
            readInflight.release();
            return CompletableFuture.failedFuture(new QueryFailure(QueryStatus.SERVER_STOPPED));
        }
        PendingQuery<R> read = new PendingQuery<>(requestIds.incrementAndGet(), groupId,
                query, consistency, payload, deadlineNanos);
        pendingQueries.put(read.requestId, read);
        read.result.whenComplete((ignored, failure) -> {
            if (read.result.isCancelled() && read.done.compareAndSet(false, true)) {
                pendingQueries.remove(read.requestId);
                readInflight.release();
            }
        });
        attemptQuery(read);
        return read.result;
    }

    private void attemptQuery(PendingQuery<?> read) {
        if (read.done.get()) return;
        long now = System.nanoTime();
        if (now >= read.deadlineNanos) {
            finishQueryFailure(read, QueryStatus.TIMEOUT);
            return;
        }
        ClientRouter.Selection selection;
        synchronized (read) {
            selection = router.selectRead(read.groupId, read.consistency, read.attempted);
            if (selection != null) {
                read.attempted.add(selection.nodeId());
                read.lastTarget = selection.nodeId();
            }
        }
        if (selection == null) {
            finishQueryFailure(read, read.lastFailure);
            return;
        }
        QueryRequest request = new QueryRequest(read.requestId, clusterId,
                read.groupId, transport.replyEndpoint(), read.consistency,
                Math.max(1, read.deadlineNanos - now), read.payload);
        try {
            transport.send(selection.endpoint(), request, read.deadlineNanos)
                    .whenComplete((ignored, failure) -> {
                        if (failure != null && !read.done.get()) attemptQuery(read);
                    });
        } catch (RuntimeException failure) {
            attemptQuery(read);
        }
    }

    private void attempt(Pending write) {
        if (write.done.get()) return;
        ClientRouter.Selection selection;
        synchronized (write) {
            selection = router.next(write.groupId, write.attempted);
            if (selection != null) {
                write.attempted.add(selection.nodeId());
                write.lastTarget = selection.nodeId();
            }
        }
        if (selection == null || System.nanoTime() >= write.deadlineNanos) {
            finishFailure(write, write.sentUnresolved
                    ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.NOT_LEADER);
            return;
        }
        WriteRequest request = new WriteRequest(write.requestId, clusterId,
                write.groupId, transport.replyEndpoint(), write.payload);
        try {
            transport.send(selection.endpoint(), request, write.deadlineNanos)
                    .whenComplete((ignored, failure) -> {
                        if (write.done.get()) return;
                        if (failure == null) {
                            write.sentUnresolved = true;
                        } else {
                            attempt(write); // No successful Aeron offer: safe retry.
                        }
                    });
        } catch (RuntimeException failure) {
            attempt(write); // Encoding/offer failed before any send.
        }
    }

    private void onResponse(WriteResponse response) {
        if (dropNextResponseForTesting.compareAndSet(true, false)) return;
        Pending write = pending.get(response.requestId());
        if (write == null || write.done.get()) return;
        switch (response.status()) {
            case SUCCESS -> {
                router.hint(write.groupId, response.leaderHint() == null
                        ? write.lastTarget : response.leaderHint());
                finishSuccess(write, new WriteResult(response.logIndex(), response.term()));
            }
            case NOT_LEADER -> {
                write.sentUnresolved = false; // Server proved no append.
                router.hint(write.groupId, response.leaderHint());
                attempt(write);
            }
            default -> finishFailure(write, response.status());
        }
    }

    private void onQueryResponse(QueryResponse response) {
        if (dropNextQueryResponseForTesting.compareAndSet(true, false)) return;
        PendingQuery<?> read = pendingQueries.get(response.requestId());
        if (read == null || read.done.get()) return;
        switch (response.status()) {
            case SUCCESS -> {
                if (response.leaderHint() != null) {
                    router.hint(read.groupId, response.leaderHint());
                } else if (read.consistency == ReadConsistency.LINEARIZABLE) {
                    router.hint(read.groupId, read.lastTarget);
                }
                finishQuerySuccess(read, response.resultPayload());
            }
            case NOT_LEADER, LEADERSHIP_CHANGED -> {
                read.lastFailure = response.status();
                router.hint(read.groupId, response.leaderHint());
                attemptQuery(read);
            }
            case UNKNOWN_GROUP -> {
                read.lastFailure = QueryStatus.UNKNOWN_GROUP;
                attemptQuery(read);
            }
            default -> finishQueryFailure(read, response.status());
        }
    }

    private <R> void finishQuerySuccess(PendingQuery<R> read, byte[] payload) {
        R decoded;
        try {
            decoded = queryCodec.decodeResult(read.query, payload);
        } catch (RuntimeException failure) {
            finishQueryFailure(read, QueryStatus.RESULT_DECODE_FAILED, failure);
            return;
        }
        if (read.done.compareAndSet(false, true)) {
            pendingQueries.remove(read.requestId);
            readInflight.release();
            read.result.complete(decoded);
        }
    }

    private void finishQueryFailure(PendingQuery<?> read, QueryStatus status) {
        finishQueryFailure(read, status, null);
    }

    private void finishQueryFailure(PendingQuery<?> read, QueryStatus status, Throwable cause) {
        if (read.done.compareAndSet(false, true)) {
            pendingQueries.remove(read.requestId);
            readInflight.release();
            read.result.completeExceptionally(new QueryFailure(status, cause));
        }
    }

    private void expireRequests() {
        long now = System.nanoTime();
        for (Pending write : pending.values()) {
            if (now >= write.deadlineNanos) {
                finishFailure(write, write.sentUnresolved
                        ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.NOT_LEADER);
            }
        }
        for (PendingQuery<?> read : pendingQueries.values()) {
            if (now >= read.deadlineNanos) finishQueryFailure(read, QueryStatus.TIMEOUT);
        }
    }

    private void transportFailed() {
        for (Pending write : pending.values()) {
            finishFailure(write, write.sentUnresolved
                    ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.SERVER_STOPPED);
        }
        for (PendingQuery<?> read : pendingQueries.values()) {
            finishQueryFailure(read, QueryStatus.SERVER_STOPPED);
        }
    }

    private void finishSuccess(Pending write, WriteResult value) {
        if (write.done.compareAndSet(false, true)) {
            pending.remove(write.requestId);
            inflight.release();
            write.result.complete(value);
        }
    }

    private void finishFailure(Pending write, WriteStatus status) {
        if (write.done.compareAndSet(false, true)) {
            pending.remove(write.requestId);
            inflight.release();
            write.result.completeExceptionally(new WriteFailure(status));
        }
    }

    public NodeId cachedLeader(GroupId groupId) {
        return router.leader(groupId);
    }

    public int inflightCount() {
        return pending.size() + pendingQueries.size();
    }

    public Endpoint replyEndpoint() {
        return transport.replyEndpoint();
    }

    /** Fault injection for the lost-response integration scenario. */
    public void dropNextResponseForTesting() {
        dropNextResponseForTesting.set(true);
    }

    /** Fault injection for a lost Query response. */
    public void dropNextQueryResponseForTesting() {
        dropNextQueryResponseForTesting.set(true);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        transport.close();
        for (Pending write : pending.values()) {
            finishFailure(write, write.sentUnresolved
                    ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.SERVER_STOPPED);
        }
        for (PendingQuery<?> read : pendingQueries.values()) {
            finishQueryFailure(read, QueryStatus.SERVER_STOPPED);
        }
        resources.close();
    }

    private static int freeUdpPort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (SocketException exception) {
            throw new IllegalStateException("cannot allocate Client reply port", exception);
        }
    }

    private static final class Pending {
        private final long requestId;
        private final GroupId groupId;
        private final byte[] payload;
        private final long deadlineNanos;
        private final Set<NodeId> attempted = new HashSet<>();
        private final CompletableFuture<WriteResult> result = new CompletableFuture<>();
        private final AtomicBoolean done = new AtomicBoolean();
        private volatile boolean sentUnresolved;
        private volatile NodeId lastTarget;

        private Pending(long requestId, GroupId groupId, byte[] payload,
                        long deadlineNanos) {
            this.requestId = requestId;
            this.groupId = groupId;
            this.payload = payload;
            this.deadlineNanos = deadlineNanos;
        }
    }

    private static final class PendingQuery<R> {
        private final long requestId;
        private final GroupId groupId;
        private final Query<R> query;
        private final ReadConsistency consistency;
        private final byte[] payload;
        private final long deadlineNanos;
        private final Set<NodeId> attempted = new HashSet<>();
        private final CompletableFuture<R> result = new CompletableFuture<>();
        private final AtomicBoolean done = new AtomicBoolean();
        private volatile NodeId lastTarget;
        private volatile QueryStatus lastFailure = QueryStatus.NOT_LEADER;

        private PendingQuery(long requestId, GroupId groupId, Query<R> query,
                             ReadConsistency consistency, byte[] payload,
                             long deadlineNanos) {
            this.requestId = requestId;
            this.groupId = groupId;
            this.query = query;
            this.consistency = consistency;
            this.payload = payload;
            this.deadlineNanos = deadlineNanos;
        }
    }

    public static final class Builder {
        private ClusterId clusterId;
        private HyperRaftDiscovery discovery;
        private AeronTransportConfig transport;
        private CommandCodec codec = new DefaultCommandCodec();
        private QueryCodec queryCodec = new DefaultQueryCodec();
        private Duration timeout = Duration.ofSeconds(5);
        private int maxInflightRequests = 256;
        private int maxPendingReadsPerClient = 256;
        private List<NodeId> bootstrapNodes;
        private Endpoint replyEndpoint;

        private Builder() {
        }

        public Builder clusterId(ClusterId value) { clusterId = value; return this; }
        public Builder discovery(HyperRaftDiscovery value) { discovery = value; return this; }
        public Builder transport(AeronTransportConfig value) { transport = value; return this; }
        public Builder commandCodec(CommandCodec value) { codec = value; return this; }
        public Builder queryCodec(QueryCodec value) { queryCodec = value; return this; }
        public Builder defaultTimeout(Duration value) { timeout = value; return this; }
        public Builder maxInflightRequests(int value) {
            maxInflightRequests = value; return this;
        }
        public Builder maxPendingReadsPerClient(int value) {
            maxPendingReadsPerClient = value; return this;
        }
        public Builder bootstrapNodes(List<NodeId> value) {
            bootstrapNodes = value == null ? null : new ArrayList<>(value);
            return this;
        }
        public Builder replyEndpoint(Endpoint value) { replyEndpoint = value; return this; }
        public HyperRaftClient build() { return new HyperRaftClient(this); }
    }
}
