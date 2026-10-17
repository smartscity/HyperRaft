package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Node-level outcomes for completed membership changes and leadership transfers.
 *
 * <p>A joint timer belongs to one Replica operation and is discarded after
 * leadership loss. It measures the local observed interval, never Raft truth.
 */
public final class MembershipObservation {
    private static final MembershipObservation DISABLED = new MembershipObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            HistogramHandle.DISABLED);

    private final CounterHandle changesSucceeded;
    private final CounterHandle changesFailed;
    private final CounterHandle transfersSucceeded;
    private final CounterHandle transfersFailed;
    private final HistogramHandle jointDuration;

    private MembershipObservation(CounterHandle changesSucceeded,
                                  CounterHandle changesFailed,
                                  CounterHandle transfersSucceeded,
                                  CounterHandle transfersFailed,
                                  HistogramHandle jointDuration) {
        this.changesSucceeded = changesSucceeded;
        this.changesFailed = changesFailed;
        this.transfersSucceeded = transfersSucceeded;
        this.transfersFailed = transfersFailed;
        this.jointDuration = jointDuration;
    }

    public static MembershipObservation disabled() {
        return DISABLED;
    }

    public static MembershipObservation bind(ObservationRegistry registry) {
        return new MembershipObservation(
                registry.counter(MetricId.MEMBERSHIP_CHANGES,
                        Map.of("result", "SUCCESS")),
                registry.counter(MetricId.MEMBERSHIP_CHANGES,
                        Map.of("result", "FAILURE")),
                registry.counter(MetricId.LEADERSHIP_TRANSFERS,
                        Map.of("result", "SUCCESS")),
                registry.counter(MetricId.LEADERSHIP_TRANSFERS,
                        Map.of("result", "FAILURE")),
                registry.histogram(MetricId.MEMBERSHIP_JOINT_DURATION, Map.of()));
    }

    public void changeSucceeded() {
        changesSucceeded.increment();
    }

    public void changeFailed() {
        changesFailed.increment();
    }

    public void transferSucceeded() {
        transfersSucceeded.increment();
    }

    public void transferFailed() {
        transfersFailed.increment();
    }

    /**
     * Begins a local timer when a Joint configuration is submitted or recovered.
     */
    public JointTimer jointStarted() {
        return new JointTimer(System.nanoTime(), jointDuration);
    }

    /**
     * One operation's observation clock; it never controls membership state.
     */
    public record JointTimer(long startedNanos, HistogramHandle duration) {
        public void completed() {
            duration.record(Math.max(0, System.nanoTime() - startedNanos)
                    / 1_000_000_000.0);
        }
    }
}
