package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;
import java.util.Map;

/**
 * Allocation-free recording alternative when metrics are disabled.
 */
public enum DisabledObservationRegistry implements ObservationRegistry {
    INSTANCE;

    @Override
    public CounterHandle counter(MetricId id, Map<String, String> labels) {
        return CounterHandle.DISABLED;
    }

    @Override
    public GaugeHandle gauge(MetricId id, Map<String, String> labels) {
        return GaugeHandle.DISABLED;
    }

    @Override
    public HistogramHandle histogram(MetricId id, Map<String, String> labels) {
        return HistogramHandle.DISABLED;
    }

    @Override
    public GroupObservation group(String groupId) {
        return GroupObservation.disabled();
    }

    @Override
    public String scrape() {
        return "";
    }

    @Override
    public void close() {}
}
