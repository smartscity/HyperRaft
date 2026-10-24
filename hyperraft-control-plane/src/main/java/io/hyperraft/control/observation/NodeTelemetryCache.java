package io.hyperraft.control.observation;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.NodeId;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Retains at most sixteen recent node probes and coalesces concurrent requests.
 *
 * <p>The calling HTTP worker performs the bounded probe outside the cache lock.
 * Overlapping requests receive REFRESHING rather than another network probe or
 * stale healthy data. A five-second cache also bounds repeated failure probes.
 */
public final class NodeTelemetryCache {
    private static final int CAPACITY = 16;
    private final Function<NodeId, NodeTelemetry> source;
    private final Map<NodeId, NodeTelemetry> values = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<NodeId> pending = new HashSet<>();

    public NodeTelemetryCache(Function<NodeId, NodeTelemetry> source) {
        this.source = java.util.Objects.requireNonNull(source, "source");
    }

    public NodeTelemetry read(NodeId node) {
        synchronized (this) {
            NodeTelemetry cached = values.get(node);
            if (cached != null) {
                Duration age = Duration.between(Instant.parse(cached.collectedAt()), Instant.now());
                if (!age.isNegative() && age.compareTo(Duration.ofSeconds(5)) < 0) {
                    return cached;
                }
            }
            if (pending.contains(node)) {
                return NodeTelemetry.unavailable(node.value(), NodeTelemetry.Availability.REFRESHING);
            }
            if (pending.size() == CAPACITY) {
                throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
            }
            pending.add(node);
        }
        try {
            NodeTelemetry result = source.apply(node);
            synchronized (this) {
                values.put(node, result);
                if (values.size() > CAPACITY) {
                    values.remove(values.keySet().iterator().next());
                }
            }
            return result;
        } finally {
            synchronized (this) {
                pending.remove(node);
            }
        }
    }
}
