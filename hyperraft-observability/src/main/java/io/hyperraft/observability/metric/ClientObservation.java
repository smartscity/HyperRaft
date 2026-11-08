package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongUnaryOperator;

/**
 * Fixed node-level matrix of client-visible terminal outcomes and latency.
 *
 * <p>Operation and result are enums; all handles are bound once during Server
 * assembly. Request IDs and payload types never become labels. Durations are
 * measured with a monotonic clock by the request owner.
 */
public final class ClientObservation {
    public enum Operation {
        WRITE, QUERY_LOCAL, QUERY_LINEARIZABLE
    }

    public enum Result {
        SUCCESS, NOT_LEADER, BACKPRESSURE, TIMEOUT, UNKNOWN_OUTCOME, FAILURE
    }

    private static final LongUnaryOperator DECREMENT_INFLIGHT = current -> Math.max(0, current - 1);
    private static final ClientObservation DISABLED = new ClientObservation(null);

    private final CounterHandle[][] requests = new CounterHandle[Operation.values().length][];
    private final HistogramHandle[][] durations = new HistogramHandle[Operation.values().length][];
    private final CounterHandle[] backpressure = new CounterHandle[Operation.values().length];
    private final CounterHandle[] unknownOutcome = new CounterHandle[Operation.values().length];
    private final GaugeHandle[] inflight = new GaugeHandle[Operation.values().length];
    private final AtomicLong[] inflightCount = new AtomicLong[Operation.values().length];

    private ClientObservation(ObservationRegistry registry) {
        for (Operation operation : Operation.values()) {
            int index = operation.ordinal();
            requests[index] = new CounterHandle[Result.values().length];
            durations[index] = new HistogramHandle[Result.values().length];
            for (Result result : Result.values()) {
                Map<String, String> labels = Map.of(
                        "operation", operation.name(), "result", result.name());
                requests[index][result.ordinal()] = registry == null
                        ? CounterHandle.DISABLED
                        : registry.counter(MetricId.CLIENT_REQUESTS, labels);
                durations[index][result.ordinal()] = registry == null
                        ? HistogramHandle.DISABLED
                        : registry.histogram(MetricId.CLIENT_REQUEST_DURATION, labels);
            }
            backpressure[index] = registry == null ? CounterHandle.DISABLED
                    : registry.counter(MetricId.CLIENT_BACKPRESSURE,
                            Map.of("operation", operation.name()));
            unknownOutcome[index] = registry == null ? CounterHandle.DISABLED
                    : registry.counter(MetricId.CLIENT_UNKNOWN_OUTCOME,
                            Map.of("operation", operation.name()));
            inflight[index] = registry == null ? GaugeHandle.DISABLED
                    : registry.gauge(MetricId.CLIENT_INFLIGHT,
                            Map.of("operation", operation.name()));
            inflightCount[index] = new AtomicLong();
        }
    }

    public static ClientObservation disabled() {
        return DISABLED;
    }

    public static ClientObservation bind(ObservationRegistry registry) {
        return new ClientObservation(registry);
    }

    /**
     * Records exactly one terminal server response for one request.
     */
    public void completed(Operation operation, Result result, long elapsedNanos) {
        int op = operation.ordinal();
        int outcome = result.ordinal();
        requests[op][outcome].increment();
        durations[op][outcome].record(Math.max(0, elapsedNanos) / 1_000_000_000.0);
        if (result == Result.BACKPRESSURE) {
            backpressure[op].increment();
        } else if (result == Result.UNKNOWN_OUTCOME) {
            unknownOutcome[op].increment();
        }
    }

    /**
     * Records one accepted request while its bounded completion credit is held.
     */
    public void inflightAccepted(Operation operation) {
        if (this != DISABLED) {
            int index = operation.ordinal();
            inflight[index].set(inflightCount[index].incrementAndGet());
        }
    }

    /**
     * Releases the gauge after the owning receipt or query process is removed.
     */
    public void inflightReleased(Operation operation) {
        if (this != DISABLED) {
            int index = operation.ordinal();
            inflight[index].set(inflightCount[index].updateAndGet(
                    DECREMENT_INFLIGHT));
        }
    }
}
