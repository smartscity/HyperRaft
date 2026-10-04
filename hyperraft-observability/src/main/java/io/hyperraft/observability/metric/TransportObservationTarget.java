package io.hyperraft.observability.metric;

/**
 * Accepts a prebound transport observer during Server assembly.
 *
 * <p>Implementations retain their own transport state and may ignore the
 * observer when observation is disabled.
 */
public interface TransportObservationTarget {
    void attachObservation(TransportObservation observation);
}
