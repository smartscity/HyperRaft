package io.hyperraft.observability.diagnostic;

/**
 * Derived, non-authoritative operational health.
 */
public enum HealthStatus {
    HEALTHY,
    DEGRADED,
    UNHEALTHY,
    UNKNOWN
}
