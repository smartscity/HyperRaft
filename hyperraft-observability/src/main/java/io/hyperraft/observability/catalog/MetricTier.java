package io.hyperraft.observability.catalog;

/**
 * Bounds the scope at which a metric may be registered.
 */
public enum MetricTier {
    NODE,
    GROUP
}
