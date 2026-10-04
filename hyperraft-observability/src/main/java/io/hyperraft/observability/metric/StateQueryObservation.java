package io.hyperraft.observability.metric;

import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Records actual business query execution on a State stripe.
 *
 * <p>The request owner retains deadline and cancellation semantics. Both
 * duration handles are bound once and use the fixed consistency label values.
 */
public final class StateQueryObservation {
    private static final StateQueryObservation DISABLED = new StateQueryObservation(
            HistogramHandle.DISABLED, HistogramHandle.DISABLED,
            CounterHandle.DISABLED);

    private final HistogramHandle localDuration;
    private final HistogramHandle linearizableDuration;
    private final CounterHandle slow;

    private StateQueryObservation(HistogramHandle localDuration,
                                  HistogramHandle linearizableDuration,
                                  CounterHandle slow) {
        this.localDuration = localDuration;
        this.linearizableDuration = linearizableDuration;
        this.slow = slow;
    }

    public static StateQueryObservation disabled() {
        return DISABLED;
    }

    public static StateQueryObservation bind(ObservationRegistry registry) {
        return new StateQueryObservation(
                registry.histogram(MetricId.STATE_QUERY_DURATION,
                        Map.of("operation", "QUERY_LOCAL")),
                registry.histogram(MetricId.STATE_QUERY_DURATION,
                        Map.of("operation", "QUERY_LINEARIZABLE")),
                registry.counter(MetricId.STATE_SLOW_QUERY, Map.of()));
    }

    /**
     * Records one executed business query, including a throwing invocation.
     */
    public void executed(ReadConsistency consistency, long elapsedNanos, boolean slowQuery) {
        if (this == DISABLED) {
            return;
        }
        double seconds = Math.max(0, elapsedNanos) / 1_000_000_000.0;
        if (consistency == ReadConsistency.LOCAL) {
            localDuration.record(seconds);
        } else {
            linearizableDuration.record(seconds);
        }
        if (slowQuery) {
            slow.increment();
        }
    }
}
