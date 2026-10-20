package io.hyperraft.control.observation;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminNodeView;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Adapts existing Admin Observe into partial, read-only inventory samples.
 *
 * <p>At most 16 requests are offered concurrently, under one total Group
 * deadline. A failed Node is omitted explicitly from response coverage. The
 * shared Client still owns request expiry and credits; this source owns no pool.
 */
public final class ClientInventorySource implements InventorySource {
    private static final int WINDOW = 16;
    private final ControlClient client;
    private final Duration timeout;

    public ClientInventorySource(ControlClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout");
        }
    }

    @Override
    public ObservedGroup observe(GroupId groupId) throws InterruptedException {
        List<NodeId> nodes = client.nodes().stream()
                .sorted(java.util.Comparator.comparing(NodeId::value)).toList();
        Map<NodeId, AdminNodeView> replies = new HashMap<>();
        long expires = System.nanoTime() + timeout.toNanos();
        for (int offset = 0; offset < nodes.size() && expires - System.nanoTime() > 0;
             offset += WINDOW) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException();
            }
            Map<NodeId, CompletableFuture<AdminResponse>> pending = new LinkedHashMap<>();
            for (NodeId node : nodes.subList(offset, Math.min(offset + WINDOW, nodes.size()))) {
                long remaining = expires - System.nanoTime();
                if (remaining > 0) {
                    pending.put(node, client.request(node, groupId,
                            new AdminCommand.Observe(), Duration.ofNanos(remaining)));
                }
            }
            for (var call : pending.entrySet()) {
                try {
                    AdminResponse response = call.getValue().get(
                            Math.max(1, expires - System.nanoTime()), TimeUnit.NANOSECONDS);
                    if (response.status() == AdminStatus.SUCCESS && response.nodeView() != null
                            && call.getKey().equals(response.nodeView().nodeId())) {
                        replies.put(call.getKey(), response.nodeView());
                    }
                } catch (ExecutionException | TimeoutException unavailable) {
                    // Partial read views retain the missing response in coverage.
                }
            }
        }
        return ObservedGroup.from(groupId, Instant.now(), client.nodes(), replies);
    }

    @Override
    public ReplicaStateObservation observeReplicaState(GroupId groupId) throws InterruptedException {
        Map<NodeId, io.hyperraft.transport.rpc.AdminReplicaState> replies = new HashMap<>();
        Map<NodeId, Long> replyTimes = new HashMap<>();
        Map<NodeId, io.hyperraft.transport.rpc.AdminCapabilities> capabilities = new HashMap<>();
        java.util.Set<NodeId> unsupported = new java.util.HashSet<>();
        java.util.Set<NodeId> unhosted = new java.util.HashSet<>();
        List<NodeId> nodes = client.nodes().stream()
                .sorted(java.util.Comparator.comparing(NodeId::value)).toList();
        long expires = System.nanoTime() + timeout.toNanos();
        for (int offset = 0; offset < nodes.size() && expires - System.nanoTime() > 0;
             offset += WINDOW / 2) {
            long requestedAt = System.nanoTime();
            Map<NodeId, CompletableFuture<AdminResponse>> pending = new LinkedHashMap<>();
            Map<NodeId, CompletableFuture<AdminResponse>> features = new LinkedHashMap<>();
            for (NodeId node : nodes.subList(offset, Math.min(offset + WINDOW / 2, nodes.size()))) {
                long remaining = expires - System.nanoTime();
                if (remaining > 0) {
                    pending.put(node, client.request(node, groupId,
                            new AdminCommand.ObserveReplicaState(null), Duration.ofNanos(remaining)));
                    features.put(node, client.request(node, groupId,
                            new AdminCommand.Capabilities(), Duration.ofNanos(remaining)));
                }
            }
            for (var call : pending.entrySet()) {
                try {
                    var response = call.getValue().get(
                            Math.max(1, expires - System.nanoTime()), TimeUnit.NANOSECONDS);
                    if (response.status() == AdminStatus.UNKNOWN_GROUP) {
                        unhosted.add(call.getKey());
                    } else if (response.status() == AdminStatus.SUCCESS
                            && response.payload() instanceof io.hyperraft.transport.rpc.AdminReplicaState state
                            && state.groupId().equals(groupId.value())
                            && state.nodeId().equals(call.getKey().value())) {
                        // Full RPC elapsed time is a conservative upper bound on transit age.
                        replies.put(call.getKey(), state.aged(TimeUnit.NANOSECONDS.toMillis(
                                Math.max(0, System.nanoTime() - requestedAt))));
                        replyTimes.put(call.getKey(), System.nanoTime());
                    }
                } catch (ExecutionException | TimeoutException unavailable) {
                    // No response is UNKNOWN availability, not proof of an old version.
                }
            }
            for (var call : features.entrySet()) {
                try {
                    var response = call.getValue().get(
                            Math.max(1, expires - System.nanoTime()), TimeUnit.NANOSECONDS);
                    if (response.payload() instanceof io.hyperraft.transport.rpc.AdminCapabilities feature
                            && feature.nodeId().equals(call.getKey().value())) {
                        capabilities.put(call.getKey(), feature);
                        if (feature.features().get("replica-state-v1")
                                == io.hyperraft.transport.rpc.AdminCapabilities.Support.UNSUPPORTED) {
                            unsupported.add(call.getKey());
                        }
                    }
                } catch (ExecutionException | TimeoutException unavailable) {
                    // Feature coverage remains unknown when no authenticated response arrives.
                }
            }
        }
        long finishedAt = System.nanoTime();
        replies.replaceAll((node, state) -> state.aged(TimeUnit.NANOSECONDS.toMillis(
                Math.max(0, finishedAt - replyTimes.get(node)))));
        return new ReplicaStateObservation(groupId, replies, unsupported, unhosted, capabilities);
    }
}
