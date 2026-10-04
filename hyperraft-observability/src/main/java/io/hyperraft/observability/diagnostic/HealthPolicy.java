package io.hyperraft.observability.diagnostic;

import java.util.List;

/**
 * Derives health from published observations without affecting Raft state.
 *
 * <p>Election gaps are degraded rather than failures. An empty or unreadable
 * diagnostic set remains UNKNOWN; the policy never guesses that a missing
 * signal is healthy.
 */
public final class HealthPolicy {
    public HealthStatus group(GroupDiagnostic group) {
        if (group == null) {
            return HealthStatus.UNKNOWN;
        }
        if (group.failed() || !group.running()) {
            return HealthStatus.UNHEALTHY;
        }
        if (group.leaderId() == null) {
            return HealthStatus.DEGRADED;
        }
        return HealthStatus.HEALTHY;
    }

    public HealthStatus node(List<GroupDiagnostic> groups) {
        if (groups.isEmpty()) {
            return HealthStatus.UNKNOWN;
        }
        HealthStatus result = HealthStatus.HEALTHY;
        for (GroupDiagnostic group : groups) {
            HealthStatus status = group(group);
            if (status == HealthStatus.UNHEALTHY) {
                return HealthStatus.UNHEALTHY;
            }
            if (status == HealthStatus.UNKNOWN) {
                result = HealthStatus.UNKNOWN;
            } else if (status == HealthStatus.DEGRADED && result == HealthStatus.HEALTHY) {
                result = HealthStatus.DEGRADED;
            }
        }
        return result;
    }
}
