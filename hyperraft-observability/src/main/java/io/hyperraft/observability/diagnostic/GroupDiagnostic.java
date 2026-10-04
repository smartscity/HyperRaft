package io.hyperraft.observability.diagnostic;

import java.util.Objects;

/**
 * Bounded, immutable, read-only Group state for on-demand diagnostics.
 *
 * <p>Indices are values rather than Prometheus labels. Failure text, peer
 * addresses, request identifiers, and payloads are excluded.
 */
public record GroupDiagnostic(
        String groupId,
        String role,
        String leaderId,
        long term,
        long lastLogIndex,
        long commitIndex,
        boolean running,
        boolean failed) {
    public GroupDiagnostic {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(role, "role");
        if (groupId.isBlank()) {
            throw new IllegalArgumentException("Blank Group identity");
        }
    }
}
