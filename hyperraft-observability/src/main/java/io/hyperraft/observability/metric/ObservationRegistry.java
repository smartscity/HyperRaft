package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Binds typed observation handles outside protocol hot paths.
 *
 * <p>Fixed labels are validated against the catalog during binding. Event
 * callbacks retain the returned handles and do not perform registry lookup.
 */
public interface ObservationRegistry extends AutoCloseable {
    CounterHandle counter(MetricId id, Map<String, String> labels);

    GaugeHandle gauge(MetricId id, Map<String, String> labels);

    HistogramHandle histogram(MetricId id, Map<String, String> labels);

    GroupObservation group(String groupId);

    String scrape();

    @Override
    void close();
}
