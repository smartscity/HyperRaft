package io.hyperraft.observability.metric;

/**
 * Prebound distribution with units fixed by the Metric Catalog.
 */
@FunctionalInterface
public interface HistogramHandle {
    HistogramHandle DISABLED = value -> {};

    void record(double value);
}
