package io.hyperraft.control.observation;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded, identity-checked projection of existing node exporter data.
 *
 * <p>Unavailable data has empty samples and UNKNOWN health. Values are original
 * numeric sample strings so NaN and infinity cannot become fabricated zeros.
 */
public record NodeTelemetry(String nodeId, String collectedAt, Availability availability,
                            ObservationHealth health, List<Group> groups,
                            List<Metric> metrics, boolean metricsTruncated) {
    public enum Availability {
        AVAILABLE,
        NOT_CONFIGURED,
        UNAVAILABLE,
        INVALID_RESPONSE,
        TOO_LARGE,
        REFRESHING
    }

    public NodeTelemetry {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(collectedAt, "collectedAt");
        Objects.requireNonNull(availability, "availability");
        Objects.requireNonNull(health, "health");
        groups = List.copyOf(groups);
        metrics = List.copyOf(metrics);
        if (groups.size() > 1024 || metrics.size() > 2048) {
            throw new IllegalArgumentException("telemetry retention bound");
        }
    }

    public static NodeTelemetry unavailable(String node, Availability reason) {
        return new NodeTelemetry(node, Instant.now().toString(), reason,
                ObservationHealth.UNKNOWN, List.of(), List.of(), false);
    }

    /**
     * Published local Group state, distinct from effective membership roles.
     */
    public record Group(String groupId, String role, String leaderId,
                         long term, long lastLogIndex, long commitIndex,
                         boolean running, boolean failed) {}

    /**
     * One exported sample with bounded decoded labels.
     */
    public record Metric(String name, Map<String, String> labels, String value) {
        public Metric {
            labels = Map.copyOf(labels);
        }
    }
}
