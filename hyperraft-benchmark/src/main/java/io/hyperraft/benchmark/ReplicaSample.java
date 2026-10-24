package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.server.HyperRaftServer;

/**
 * Read-only benchmark observation of one replica, never a Raft state owner.
 *
 * <p>Fields are sampled from separate public views and need not be atomic with
 * each other. Verification polls until every replica agrees after load drains.
 */
record ReplicaSample(NodeId node, GroupId group, String role, long term,
                     long electionRound, long committed, long applied,
                     boolean running, String failure, int pendingWrites,
                     boolean pendingApply, long counter) {
    static ReplicaSample capture(HyperRaftServer server, GroupId group, long counter) {
        var view = server.view(group);
        var apply = server.applyView(group);
        return new ReplicaSample(view.nodeId(), group, view.role().name(),
                view.currentTerm(), view.electionRound(), view.commitIndex(),
                apply.appliedIndex(), view.running(), view.failure(),
                server.pendingWrites(group), apply.pendingApply(), counter);
    }

    boolean leader() {
        return role.equals("LEADER");
    }
}
