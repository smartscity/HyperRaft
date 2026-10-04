package io.hyperraft.observability.catalog;

import java.util.List;
import java.util.Objects;

/**
 * Immutable declaration of one exported metric.
 *
 * <p>Bucket boundaries are in the declared base unit. Callers receive a
 * defensive copy so registration cannot change the catalog.
 */
public record MetricDescriptor(
        MetricId id,
        String name,
        MetricKind kind,
        String unit,
        MetricTier tier,
        List<String> labels,
        String help,
        double[] buckets) {

    public MetricDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(unit, "unit");
        Objects.requireNonNull(tier, "tier");
        labels = List.copyOf(labels);
        Objects.requireNonNull(help, "help");
        buckets = buckets.clone();
    }

    @Override
    public double[] buckets() {
        return buckets.clone();
    }
}
