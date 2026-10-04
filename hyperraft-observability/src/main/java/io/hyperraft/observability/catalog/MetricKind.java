package io.hyperraft.observability.catalog;

/**
 * The three supported Prometheus instrument shapes.
 */
public enum MetricKind {
    COUNTER,
    GAUGE,
    HISTOGRAM
}
