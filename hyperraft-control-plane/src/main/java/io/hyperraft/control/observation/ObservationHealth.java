package io.hyperraft.control.observation;

/**
 * Advisory health of sampled state, never a quorum certificate or write guarantee.
 */
public enum ObservationHealth {
    HEALTHY, DEGRADED, UNHEALTHY, UNKNOWN
}
