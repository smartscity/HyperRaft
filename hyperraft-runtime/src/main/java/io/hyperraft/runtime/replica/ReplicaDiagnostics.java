package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.observability.catalog.MetricId;
import io.hyperraft.observability.metric.GroupObservation;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.LogStorage;
import java.util.function.LongSupplier;

/**
 * Publishes immutable read models; readers never reach dispatcher-owned
 * election state.
 */
final class ReplicaDiagnostics implements Runnable {
    private final ReplicaTopology topology;
    private final ReplicaElection election;
    private final LogStorage log;
    private final ReplicaLifecycle lifecycle;
    private final LongSupplier appliedIndex;
    private final LongSupplier maxLag;
    private final GroupObservation observation;
    private final Runnable invalidateWrites;
    private volatile Snapshot snapshot;

    record CommitReadiness(long term, long index, boolean currentTermCommitted) {}

    private record Snapshot(ReplicaView view, ElectionState election, CommitReadiness commit) {}

    ReplicaDiagnostics(
            ReplicaTopology topology,
            ReplicaElection election,
            LogStorage log,
            ReplicaLifecycle lifecycle,
            LongSupplier appliedIndex,
            LongSupplier maxLag,
            GroupObservation observation, Runnable invalidateWrites) {
        this.topology = topology;
        this.election = election;
        this.log = log;
        this.lifecycle = lifecycle;
        this.appliedIndex = appliedIndex;
        this.maxLag = maxLag;
        this.observation = observation;
        this.invalidateWrites = invalidateWrites;
        run();
    }

    @Override
    public void run() {
        ReplicaView view = new ReplicaView(
                                topology.nodeId(),
                                topology.groupId(),
                                election.role(),
                                election.currentTerm(),
                                election.leaderId(),
                                election.votedFor(),
                                election.roundNumber(),
                                log.lastIndex(),
                                log.lastTerm(),
                                log.commitIndex(),
                                lifecycle.running(),
                                lifecycle.failure());
        Snapshot previous = snapshot;
        snapshot = new Snapshot(view, election.snapshot(log.lastIndex(), log.lastTerm()),
                snapshot == null ? null : snapshot.commit());
        if (previous != null && (previous.view().currentTerm() != view.currentTerm()
                || previous.view().role() != view.role()
                || previous.view().running() != view.running())) {
            invalidateWrites.run();
        }
        publish(view);
    }

    private void publish(ReplicaView view) {
        try {
            observation.set(MetricId.RAFT_TERM, view.currentTerm());
            observation.set(MetricId.RAFT_ROLE,
                    view.role() == ReplicaRole.LEADER ? 1 : 0);
            observation.set(MetricId.LOG_LAST_INDEX, view.lastLogIndex());
            observation.set(MetricId.RAFT_COMMIT_INDEX, view.commitIndex());
            observation.set(MetricId.STATE_APPLIED_INDEX, appliedIndex.getAsLong());
            observation.set(MetricId.SNAPSHOT_LAST_INCLUDED_INDEX, log.boundaryIndex());
            observation.set(MetricId.REPLICATION_MAX_LAG, maxLag.getAsLong());
            observation.set(MetricId.GROUP_HEALTH,
                    !view.running() ? 0 : view.failure() != null || view.leaderId() == null ? 1 : 2);
        } catch (RuntimeException ignored) {
            // An observation failure never changes the published Replica view.
        }
    }

    ReplicaView view() {
        return snapshot.view();
    }

    ElectionState electionState() {
        return snapshot.election();
    }

    /**
     * Publishes the current-term boundary already checked by ReadIndex admission.
     */
    void committed(long term, long index, boolean ready) {
        Snapshot previous = snapshot;
        CommitReadiness value = previous.commit();
        if (value == null || value.term() != term || value.index() != index
                || value.currentTermCommitted() != ready) {
            snapshot = new Snapshot(previous.view(), previous.election(),
                    new CommitReadiness(term, index, ready));
        }
    }

    CommitReadiness commitReadiness() {
        return snapshot.commit();
    }
}
