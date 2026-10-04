package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

/**
 * Transport-neutral view of the allowlisted Aeron driver system counters.
 *
 * <p>Sampling is called only by a shared observation worker. Missing counters
 * are omitted. Peer, stream, session, and image positions never enter this
 * Prometheus source.
 */
@FunctionalInterface
public interface AeronCounterSource {
    void sample(SampleConsumer consumer);

    @FunctionalInterface
    interface SampleConsumer {
        void accept(MetricId id, long value);
    }
}
