package io.hyperraft.observability.metric;

/**
 * Prebound published numeric value.
 *
 * <p>Scrapes read only this published value and never call the subsystem
 * that owns it.
 */
@FunctionalInterface
public interface GaugeHandle {
    GaugeHandle DISABLED = value -> {};

    void set(double value);
}
