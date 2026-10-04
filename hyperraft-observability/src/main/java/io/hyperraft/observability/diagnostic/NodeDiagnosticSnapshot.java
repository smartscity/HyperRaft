package io.hyperraft.observability.diagnostic;

import java.util.List;
import java.util.Objects;

/**
 * Immutable on-demand node diagnostics and derived health.
 */
public record NodeDiagnosticSnapshot(
        String clusterId,
        String nodeId,
        HealthStatus health,
        List<GroupDiagnostic> groups) {
    public NodeDiagnosticSnapshot {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(health, "health");
        groups = List.copyOf(groups);
    }
}
