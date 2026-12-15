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
            GroupObservation observation) {
        this.topology = topology;
        this.election = election;
        this.log = log;
        this.lifecycle = lifecycle;
        this.appliedIndex = appliedIndex;
        this.maxLag = maxLag;
        this.observation = observation;
        run();
    }

    @Override
    public void run() {
        update(log.lastIndex(), log.lastTerm(), log.commitIndex());
    }

    /**
     * Publishes the terminal lifecycle and original failure without probing
     * a possibly poisoned log or racing an accepted worker during shutdown.
     * The positions are the last ones observed by this dispatcher.
     */
    void stopped() {
        var last = snapshot.view();
        update(last.lastLogIndex(), last.lastLogTerm(), last.commitIndex());
    }

    private void update(long lastIndex, long lastTerm, long commit) {
        ReplicaView view = new ReplicaView(topology.nodeId(), topology.groupId(),
                election.role(), election.currentTerm(), election.leaderId(),
                election.votedFor(), election.roundNumber(), lastIndex, lastTerm,
                commit, lifecycle.running(), lifecycle.failure());
        snapshot = new Snapshot(view, election.snapshot(lastIndex, lastTerm),
                snapshot == null || !view.running() ? null : snapshot.commit());
        publish(view);
    }

    private void publish(ReplicaView view) {
        try {
            observation.set(MetricId.RAFT_TERM, view.currentTerm());
            observation.set(MetricId.RAFT_ROLE,
                    view.role() == ReplicaRole.LEADER ? 1 : 0);
            observation.set(MetricId.LOG_LAST_INDEX, view.lastLogIndex());
            observation.set(MetricId.RAFT_COMMIT_INDEX, view.commitIndex());
            if (!view.running()) {
                observation.set(MetricId.GROUP_HEALTH, 0);
                return;
            }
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
