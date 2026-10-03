package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.LogStorage;

/**
 * Publishes immutable read models; readers never reach dispatcher-owned
 * election state.
 */
final class ReplicaDiagnostics implements Runnable {
    private final ReplicaTopology topology;
    private final ReplicaElection election;
    private final LogStorage log;
    private final ReplicaLifecycle lifecycle;
    private volatile Snapshot snapshot;

    private record Snapshot(ReplicaView view, ElectionState election) {}

    ReplicaDiagnostics(
            ReplicaTopology topology,
            ReplicaElection election,
            LogStorage log,
            ReplicaLifecycle lifecycle) {
        this.topology = topology;
        this.election = election;
        this.log = log;
        this.lifecycle = lifecycle;
        run();
    }

    @Override
    public void run() {
        snapshot =
                new Snapshot(
                        new ReplicaView(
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
                                lifecycle.failure()),
                        election.snapshot(log.lastIndex(), log.lastTerm()));
    }

    ReplicaView view() {
        return snapshot.view();
    }

    ElectionState electionState() {
        return snapshot.election();
    }
}
