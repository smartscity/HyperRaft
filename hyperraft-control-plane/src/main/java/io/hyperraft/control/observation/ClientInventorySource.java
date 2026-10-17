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
}
