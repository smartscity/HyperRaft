package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.follower.FollowerReplication;

/** Follower validation, asynchronous storage, then response; never acknowledges an unfinished write. */
final class FollowerAppendFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaPeerChannel peers;
    private final RoleTransitionFlow transitions;
    private final Runnable committed;
    private final FollowerReplication replication = new FollowerReplication();

    FollowerAppendFlow(ReplicaElection election, ReplicaStorage storage,
            ReplicaPeerChannel peers, RoleTransitionFlow transitions, Runnable committed) {
        this.election = election;
        this.storage = storage;
        this.peers = peers;
        this.transitions = transitions;
        this.committed = committed;
    }

    void onReplication(PeerRequest<Replication> request) {
        var payload = request.payload();
        if (!payload.leaderId().equals(request.source())) {
            return;
        }
        if (payload.term() < election.currentTerm()) {
            peers.replicationResult(request, new ReplicationResult(election.currentTerm(), false, 0, 0));
        } else if (payload.term() > election.currentTerm()) {
            transitions.higherTerm(payload.term(), () -> accept(request));
        } else {
            accept(request);
        }
    }

    private void accept(PeerRequest<Replication> request) {
        transitions.follow(request.source());
        var log = storage.log();
        var decision = replication.inspect(log, request.payload());
        if (!decision.accepted()) {
            peers.replicationResult(request, new ReplicationResult(election.currentTerm(),
                    false, 0, decision.conflictIndex()));
            return;
        }
        var response = new ReplicationResult(election.currentTerm(), true, decision.matchIndex(), 0);
        if (decision.keepIndex() == log.lastIndex() && decision.replacement().isEmpty()
                && decision.commitIndex() == log.commitIndex()) {
            peers.replicationResult(request, response);
            return;
        }
        long beforeCommit = log.commitIndex();
        storage.submit(() -> log.replaceSuffix(decision.keepIndex(), decision.replacement(),
                decision.commitIndex()), () -> {
            if (log.commitIndex() > beforeCommit) {
                committed.run();
            }
            peers.replicationResult(request, response);
        }, ignored -> {
        });
    }
}
