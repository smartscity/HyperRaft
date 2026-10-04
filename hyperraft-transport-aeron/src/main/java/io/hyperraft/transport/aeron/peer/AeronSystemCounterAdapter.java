package io.hyperraft.transport.aeron.peer;

import io.aeron.driver.status.SystemCounterDescriptor;
import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.AeronCounterSource;
import org.agrona.concurrent.status.CountersReader;

/**
 * Allowlists Aeron driver system counters using their stable numeric keys.
 *
 * <p>Counter labels and per-stream positions are never parsed or exported.
 * Missing version-specific counters are simply absent. The caller samples
 * this adapter outside Aeron's agent duty cycle.
 */
final class AeronSystemCounterAdapter {
    private AeronSystemCounterAdapter() {}

    static void sample(CountersReader reader, AeronCounterSource.SampleConsumer consumer) {
        reader.forEach((counterId, typeId, keyBuffer, label) -> {
            if (typeId != SystemCounterDescriptor.SYSTEM_COUNTER_TYPE_ID) {
                return;
            }
            SystemCounterDescriptor nativeId = SystemCounterDescriptor.get(keyBuffer.getInt(0));
            MetricId metric = metric(nativeId);
            if (metric != null) {
                consumer.accept(metric, reader.getCounterValue(counterId));
            }
        });
    }

    private static MetricId metric(SystemCounterDescriptor nativeId) {
        if (nativeId == null) {
            return null;
        }
        return switch (nativeId) {
            case BYTES_SENT -> MetricId.AERON_BYTES_SENT;
            case BYTES_RECEIVED -> MetricId.AERON_BYTES_RECEIVED;
            case RECEIVER_PROXY_FAILS -> MetricId.AERON_RECEIVER_PROXY_FAILS;
            case SENDER_PROXY_FAILS -> MetricId.AERON_SENDER_PROXY_FAILS;
            case CONDUCTOR_PROXY_FAILS -> MetricId.AERON_CONDUCTOR_PROXY_FAILS;
            case NAK_MESSAGES_SENT -> MetricId.AERON_NAK_SENT;
            case NAK_MESSAGES_RECEIVED -> MetricId.AERON_NAK_RECEIVED;
            case HEARTBEATS_SENT -> MetricId.AERON_HEARTBEATS_SENT;
            case HEARTBEATS_RECEIVED -> MetricId.AERON_HEARTBEATS_RECEIVED;
            case RETRANSMITS_SENT -> MetricId.AERON_RETRANSMITS;
            case RETRANSMITTED_BYTES -> MetricId.AERON_RETRANSMITTED_BYTES;
            case FLOW_CONTROL_UNDER_RUNS -> MetricId.AERON_FLOW_UNDER_RUNS;
            case FLOW_CONTROL_OVER_RUNS -> MetricId.AERON_FLOW_OVER_RUNS;
            case SENDER_FLOW_CONTROL_LIMITS -> MetricId.AERON_FLOW_CONTROL_LIMITS;
            case INVALID_PACKETS -> MetricId.AERON_INVALID_PACKETS;
            case ERRORS -> MetricId.AERON_ERRORS;
            case SHORT_SENDS -> MetricId.AERON_SHORT_SENDS;
            case CLIENT_TIMEOUTS -> MetricId.AERON_CLIENT_TIMEOUTS;
            case CONDUCTOR_CYCLE_TIME_THRESHOLD_EXCEEDED -> MetricId.AERON_CONDUCTOR_CYCLE_EXCEEDED;
            case SENDER_CYCLE_TIME_THRESHOLD_EXCEEDED -> MetricId.AERON_SENDER_CYCLE_EXCEEDED;
            case RECEIVER_CYCLE_TIME_THRESHOLD_EXCEEDED -> MetricId.AERON_RECEIVER_CYCLE_EXCEEDED;
            case IMAGES_REJECTED -> MetricId.AERON_IMAGES_REJECTED;
            case PUBLICATIONS_REVOKED -> MetricId.AERON_PUBLICATIONS_REVOKED;
            case CONDUCTOR_MAX_CYCLE_TIME -> MetricId.AERON_CONDUCTOR_MAX_CYCLE;
            case SENDER_MAX_CYCLE_TIME -> MetricId.AERON_SENDER_MAX_CYCLE;
            case RECEIVER_MAX_CYCLE_TIME -> MetricId.AERON_RECEIVER_MAX_CYCLE;
            case BYTES_CURRENTLY_MAPPED -> MetricId.AERON_MAPPED_BYTES;
            default -> null;
        };
    }
}
