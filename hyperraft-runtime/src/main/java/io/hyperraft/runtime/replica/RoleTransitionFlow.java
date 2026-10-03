package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;

/** The single collaboration boundary for term/role changes and leadership-scoped work. */
final class RoleTransitionFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final LeaderReplicationFlow leader;
    private final ReplicaReads reads;
    private final Runnable publish;

    RoleTransitionFlow(ReplicaElection election, ReplicaStorage storage,
            LeaderReplicationFlow leader, ReplicaReads reads, Runnable publish) {
        this.election = election;
        this.storage = storage;
        this.leader = leader;
        this.reads = reads;
        this.publish = publish;
    }

    void higherTerm(long term, Runnable afterPersistence) {
        if (!election.advanceTerm(term)) {
            return;
        }
        reads.invalidate(Reason.LEADERSHIP_CHANGED);
        leader.stop();
        publish.run();
        storage.saveElection(election, afterPersistence);
    }

    void follow(NodeId leaderId) {
        if (election.role() == ReplicaRole.LEADER) {
            reads.invalidate(Reason.LEADERSHIP_CHANGED);
        }
        election.follow(leaderId);
        leader.stop();
        publish.run();
    }

    void elected() {
        if (!election.becomeLeader()) {
            return;
        }
        publish.run();
        leader.start();
    }
}
