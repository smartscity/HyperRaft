package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Aggregates Replica Agent cycle and failure signals at one node.
 *
 * <p>The 50 ms threshold is an initial operational default, not a latency
 * objective. The hot path performs one monotonic end-clock read and bounded
 * atomic updates, with no histogram or dynamic label registration.
 */
public final class AgentObservation {
    private static final long REPLICA_THRESHOLD_NANOS = 50_000_000L;
    private static final AgentObservation DISABLED = new AgentObservation(
            GaugeHandle.DISABLED, CounterHandle.DISABLED, CounterHandle.DISABLED);

    private final GaugeHandle maxCycle;
    private final CounterHandle exceeded;
    private final CounterHandle failures;
    private volatile long maxNanos;

    private AgentObservation(GaugeHandle maxCycle, CounterHandle exceeded,
                             CounterHandle failures) {
        this.maxCycle = maxCycle;
        this.exceeded = exceeded;
        this.failures = failures;
    }

    public static AgentObservation disabled() {
        return DISABLED;
    }

    public static AgentObservation bind(ObservationRegistry registry) {
        Map<String, String> label = Map.of("agent", "replica");
        return new AgentObservation(
                registry.gauge(MetricId.RUNTIME_AGENT_CYCLE_MAX, label),
                registry.counter(MetricId.RUNTIME_AGENT_CYCLE_THRESHOLD, label),
                registry.counter(MetricId.RUNTIME_AGENT_FAILURES, label));
    }

    /**
     * Observes one completed duty cycle without retaining per-Group state.
     */
    public void completedCycle(long startedNanos) {
        if (this == DISABLED) {
            return;
        }
        long elapsed = Math.max(0, System.nanoTime() - startedNanos);
        if (elapsed >= REPLICA_THRESHOLD_NANOS) {
            exceeded.increment();
        }
        if (elapsed > maxNanos) {
            publishNewMaximum(elapsed);
        }
    }

    /**
     * Counts a caught Replica Agent failure before its existing lifecycle path.
     */
    public void failed() {
        if (this != DISABLED) {
            failures.increment();
        }
    }

    private synchronized void publishNewMaximum(long elapsed) {
        if (elapsed > maxNanos) {
            maxNanos = elapsed;
            maxCycle.set(elapsed / 1_000_000_000.0);
        }
    }
}
