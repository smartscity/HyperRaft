package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.storage.log.LogStorage;

/** Higher term takes precedence over both ReadIndex and replication acknowledgement correlation. */
final class ReplicationResponseHandler {
    private final ReplicaElection election;
    private final RoleTransitionFlow transitions;
    private final ReplicaReads reads;
    private final LeaderReplicationFlow leader;
    private final LogStorage log;

    ReplicationResponseHandler(ReplicaElection election, RoleTransitionFlow transitions,
            ReplicaReads reads, LeaderReplicationFlow leader, LogStorage log) {
        this.election = election;
        this.transitions = transitions;
        this.reads = reads;
        this.leader = leader;
        this.log = log;
    }

    void onResult(PeerRequest<ReplicationResult> reply) {
        if (reply.payload().term() > election.currentTerm()) {
            transitions.higherTerm(reply.payload().term(), () -> {
            });
            return;
        }
        if (election.role() != ReplicaRole.LEADER || reply.payload().term() != election.currentTerm()) {
            return;
        }
        if (!reads.onResult(reply, election.currentTerm(), log.commitIndex())) {
            leader.onResult(reply);
        }
    }
}
