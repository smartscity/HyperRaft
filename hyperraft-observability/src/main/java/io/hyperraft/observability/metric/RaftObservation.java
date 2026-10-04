package io.hyperraft.observability.metric;

import io.hyperraft.observability.catalog.MetricId;

import java.util.Map;

/**
 * Prebound node-level observations of completed Raft leadership semantics.
 *
 * <p>The Runtime transition owner calls these methods only after a decision
 * has taken effect. None of these counters controls a Raft decision.
 */
public final class RaftObservation {
    private static final RaftObservation DISABLED = new RaftObservation(
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED, CounterHandle.DISABLED,
            CounterHandle.DISABLED);

    private final CounterHandle won;
    private final CounterHandle lost;
    private final CounterHandle leaderChanges;
    private final CounterHandle higherTermStepdowns;
    private final CounterHandle leaderConflictStepdowns;
    private final CounterHandle grantedVotes;
    private final CounterHandle deniedVotes;

    private RaftObservation(CounterHandle won, CounterHandle lost,
                            CounterHandle leaderChanges,
                            CounterHandle higherTermStepdowns,
                            CounterHandle leaderConflictStepdowns,
                            CounterHandle grantedVotes, CounterHandle deniedVotes) {
        this.won = won;
        this.lost = lost;
        this.leaderChanges = leaderChanges;
        this.higherTermStepdowns = higherTermStepdowns;
        this.leaderConflictStepdowns = leaderConflictStepdowns;
        this.grantedVotes = grantedVotes;
        this.deniedVotes = deniedVotes;
    }

    public static RaftObservation disabled() {
        return DISABLED;
    }

    public static RaftObservation bind(ObservationRegistry registry) {
        return new RaftObservation(
                registry.counter(MetricId.RAFT_ELECTIONS, Map.of("result", "WON")),
                registry.counter(MetricId.RAFT_ELECTIONS, Map.of("result", "LOST")),
                registry.counter(MetricId.RAFT_LEADER_CHANGES, Map.of()),
                registry.counter(MetricId.RAFT_STEPDOWNS, Map.of("reason", "HIGHER_TERM")),
                registry.counter(MetricId.RAFT_STEPDOWNS, Map.of("reason", "LEADER_CONFLICT")),
                registry.counter(MetricId.RAFT_VOTES, Map.of("result", "GRANTED")),
                registry.counter(MetricId.RAFT_VOTES, Map.of("result", "DENIED")));
    }

    public void electionWon() {
        won.increment();
        leaderChanges.increment();
    }

    public void electionLost() {
        lost.increment();
    }

    public void higherTermStepdown() {
        higherTermStepdowns.increment();
    }

    public void leaderConflictStepdown() {
        leaderConflictStepdowns.increment();
    }

    public void newLeaderObserved() {
        leaderChanges.increment();
    }

    public void voteReplied(boolean granted) {
        if (granted) {
            grantedVotes.increment();
        } else {
            deniedVotes.increment();
        }
    }
}
