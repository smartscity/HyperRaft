package io.hyperraft.client.admin;

import io.hyperraft.client.request.ClientRequestIds;
import io.hyperraft.client.request.ClientResultDelivery;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * Bounded, correlated control requests over one shared Aeron Client endpoint.
 *
 * <p>The Registry supplies Node addresses only. Each operation must observe
 * actual Raft state again after a timeout or ambiguous reply. The single
 * managed poller maintains deadlines. Use an application executor for
 * blocking continuations. Reentry while both result workers are occupied
 * fails with BACKPRESSURE before admission.
 */
public final class ControlClient implements AutoCloseable {
    private final ClusterId clusterId;
    private final Registry registry;
    private final Set<NodeId> members;
    private final AeronWriteClient transport;
    private final ManagedExecutor poller;
    private final Semaphore credits;
    private final ClientResultDelivery delivery;
    private final Map<Long, Pending> pending = new ConcurrentHashMap<>();
    private volatile boolean closed;

    /**
     * Starts one shared endpoint with a fixed pending request bound.
     */
    public ControlClient(ClusterId clusterId, Registry registry,
                         AeronTransportConfig config, Endpoint replyEndpoint,
                         int maxPending) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.registry = Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(config, "config");
        this.members = Set.copyOf(registry.clusterNodes().getOrDefault(clusterId, Set.of()));
        if (members.isEmpty() || maxPending < 1) {
            throw new IllegalArgumentException("invalid control Client topology or bound");
        }
        for (NodeId member : members) {
            if (!config.provider().equals(registry.transportProviders().get(member))) {
                throw new IllegalArgumentException("control Client transport mismatch");
            }
        }
        this.credits = new Semaphore(maxPending);
        this.transport = new AeronWriteClient(replyEndpoint, config);
        this.delivery = new ClientResultDelivery(maxPending);
        this.poller = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-control-rpc", 1, 1, ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
        try {
            transport.start(ignored -> {}, ignored -> {}, this::receive,
                    this::expire, this::failAll, poller.executor());
        } catch (RuntimeException failure) {
            poller.close();
            delivery.close();
            throw failure;
        }
    }

    /**
     * Sends a command to an explicitly named Node and returns its correlated response.
     *
     * <p>Timeout or send failure is ambiguous about any remote Raft effect.
     */
    public CompletableFuture<AdminResponse> request(NodeId node, GroupId group,
                                                    AdminCommand command, Duration timeout) {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout");
        }
        long deadline = System.nanoTime() + timeout.toNanos();
        return delivery.deliver(() -> submit(node, group, command, deadline),
                () -> new ControlClientFailure(ControlClientFailure.Reason.BACKPRESSURE),
                () -> new ControlClientFailure(ControlClientFailure.Reason.STOPPED));
    }

    private CompletableFuture<AdminResponse> submit(
            NodeId node, GroupId group, AdminCommand command, long deadline) {
        var result = new CompletableFuture<AdminResponse>();
        if (closed) {
            result.completeExceptionally(new ControlClientFailure(ControlClientFailure.Reason.STOPPED));
            return result;
        }
        if (!members.contains(node)) {
            result.completeExceptionally(new ControlClientFailure(ControlClientFailure.Reason.UNKNOWN_NODE));
            return result;
        }
        long id = ClientRequestIds.SHARED.getAsLong();
        if (!credits.tryAcquire()) {
            result.completeExceptionally(new ControlClientFailure(ControlClientFailure.Reason.BACKPRESSURE));
            return result;
        }
        Pending admitted = new Pending(deadline, result);
        pending.put(id, admitted);
        if (closed) {
            complete(id, null, new ControlClientFailure(ControlClientFailure.Reason.STOPPED));
            return result;
        }
        Endpoint target = registry.nodes().get(node).endpoint();
        try {
            AdminRequest request = new AdminRequest(id, clusterId, group,
                    transport.replyEndpoint(), command);
            transport.send(target, request, deadline).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    complete(id, null, new ControlClientFailure(
                            ControlClientFailure.Reason.TRANSPORT, failure));
                }
            });
        } catch (RuntimeException failure) {
            complete(id, null, new ControlClientFailure(
                    ControlClientFailure.Reason.TRANSPORT, failure));
        }
        return result;
    }

    public Set<NodeId> nodes() {
        return members;
    }

    private void receive(AdminResponse response) {
        complete(response.requestId(), response, null);
    }

    private void expire() {
        long now = System.nanoTime();
        pending.forEach((id, call) -> {
            if (now - call.deadline >= 0) {
                complete(id, null, new ControlClientFailure(ControlClientFailure.Reason.TIMEOUT));
            }
        });
    }

    private void failAll() {
        pending.keySet().forEach(id -> complete(id, null,
                new ControlClientFailure(ControlClientFailure.Reason.TRANSPORT)));
    }

    private void complete(long id, AdminResponse response, RuntimeException failure) {
        Pending call = pending.remove(id);
        if (call == null) {
            return;
        }
        credits.release();
        if (failure == null) {
            call.result.complete(response);
        } else {
            call.result.completeExceptionally(failure);
        }
    }

    @Override
    public void close() {
        closed = true;
        failAll();
        try {
            transport.close();
        } finally {
            poller.close();
            delivery.close();
        }
    }

    private record Pending(long deadline, CompletableFuture<AdminResponse> result) {}
}
