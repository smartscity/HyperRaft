package io.hyperraft.client;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.command.WriteResult;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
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
    private final Duration defaultTimeout;
    private final ClientRouter router;
    private final AeronWriteClient transport;
    private final ClientResources resources;
    private final Semaphore inflight;
    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private final AtomicLong requestIds = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean dropNextResponseForTesting = new AtomicBoolean();

    private HyperRaftClient(Builder builder) {
        clusterId = Objects.requireNonNull(builder.clusterId, "clusterId");
        codec = Objects.requireNonNull(builder.codec, "commandCodec");
        defaultTimeout = Objects.requireNonNull(builder.timeout, "timeout");
        if (defaultTimeout.isZero() || defaultTimeout.isNegative()
                || builder.maxInflightRequests < 1) {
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
        Endpoint reply = builder.replyEndpoint == null
                ? new Endpoint("127.0.0.1", freeUdpPort()) : builder.replyEndpoint;
        transport = new AeronWriteClient(reply, config);
        resources = new ClientResources();
        try {
            transport.start(this::onResponse, this::expireRequests,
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

    private void expireRequests() {
        long now = System.nanoTime();
        for (Pending write : pending.values()) {
            if (now >= write.deadlineNanos) {
                finishFailure(write, write.sentUnresolved
                        ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.NOT_LEADER);
            }
        }
    }

    private void transportFailed() {
        for (Pending write : pending.values()) {
            finishFailure(write, write.sentUnresolved
                    ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.SERVER_STOPPED);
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
        return pending.size();
    }

    public Endpoint replyEndpoint() {
        return transport.replyEndpoint();
    }

    /** Fault injection for the lost-response integration scenario. */
    public void dropNextResponseForTesting() {
        dropNextResponseForTesting.set(true);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        transport.close();
        for (Pending write : pending.values()) {
            finishFailure(write, write.sentUnresolved
                    ? WriteStatus.UNKNOWN_OUTCOME : WriteStatus.SERVER_STOPPED);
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

    public static final class Builder {
        private ClusterId clusterId;
        private HyperRaftDiscovery discovery;
        private AeronTransportConfig transport;
        private CommandCodec codec = new DefaultCommandCodec();
        private Duration timeout = Duration.ofSeconds(5);
        private int maxInflightRequests = 256;
        private List<NodeId> bootstrapNodes;
        private Endpoint replyEndpoint;

        private Builder() {
        }

        public Builder clusterId(ClusterId value) { clusterId = value; return this; }
        public Builder discovery(HyperRaftDiscovery value) { discovery = value; return this; }
        public Builder transport(AeronTransportConfig value) { transport = value; return this; }
        public Builder commandCodec(CommandCodec value) { codec = value; return this; }
        public Builder defaultTimeout(Duration value) { timeout = value; return this; }
        public Builder maxInflightRequests(int value) {
            maxInflightRequests = value; return this;
        }
        public Builder bootstrapNodes(List<NodeId> value) {
            bootstrapNodes = value == null ? null : new ArrayList<>(value);
            return this;
        }
        public Builder replyEndpoint(Endpoint value) { replyEndpoint = value; return this; }
        public HyperRaftClient build() { return new HyperRaftClient(this); }
    }
}
