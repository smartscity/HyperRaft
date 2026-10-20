package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.observability.metric.MembershipObservation;

/**
 * Coordinates one Leader-initiated transfer without owning election state.
 *
 * <p>The existing Leader replication session supplies the catch-up barrier.
 * The target's ElectionFlow persists its self-vote before formal requests.
 * Completion requires observing the target as actual Leader; a sent trigger
 * or a lost response cannot certify leadership.
 */
final class LeadershipTransferFlow {
    private final ReplicaElection election;
    private final LeaderReplicationFlow leader;
    private final ReplicaPeerChannel peers;
    private final MembershipChangeFlow changes;
    private final long timeoutNanos;
    private final MembershipObservation observation;
    private LeadershipTransferOperation active;

    LeadershipTransferFlow(ReplicaElection election, LeaderReplicationFlow leader,
                           ReplicaPeerChannel peers, MembershipChangeFlow changes,
                           long timeoutNanos) {
        this(election, leader, peers, changes, timeoutNanos,
                MembershipObservation.disabled());
    }

    LeadershipTransferFlow(ReplicaElection election, LeaderReplicationFlow leader,
                           ReplicaPeerChannel peers, MembershipChangeFlow changes,
                           long timeoutNanos, MembershipObservation observation) {
        this.election = election;
        this.leader = leader;
        this.peers = peers;
        this.changes = changes;
        if (timeoutNanos <= 0) {
            throw new IllegalArgumentException("transfer timeout");
        }
        this.timeoutNanos = timeoutNanos;
        this.observation = observation;
    }

    void transfer(ReplicaInbox.Transfer request) {
        if (election.role() != ReplicaRole.LEADER) {
            reject(request, Reason.NOT_LEADER);
            return;
        }
        if (active != null) {
            if (active.target().equals(request.target())) {
                active.result().whenComplete((leaderId, failure) -> {
                    if (failure == null) {
                        request.result().complete(leaderId);
                    } else {
                        request.result().completeExceptionally(failure);
                    }
                });
            } else {
                reject(request, Reason.LEADERSHIP_TRANSFER_IN_PROGRESS);
            }
            return;
        }
        if (!changes.canTransferLeadership()) {
            reject(request, Reason.MEMBERSHIP_CHANGE_IN_PROGRESS);
            return;
        }
        NodeId target = request.target();
        if (target.equals(peers.localNode()) || !election.isVoter(target)) {
            reject(request, Reason.INVALID_TRANSFER_TARGET);
            return;
        }
        long barrier = leader.lastIndex();
        active = new LeadershipTransferOperation(target, barrier,
                System.nanoTime() + timeoutNanos, request.result());
        leader.sendAll();
    }

    /**
     * Advances a pending request only on the Group's serial Replica owner.
     */
    boolean tick(long now) {
        LeadershipTransferOperation operation = active;
        if (operation == null) {
            return false;
        }
        if (election.role() != ReplicaRole.LEADER) {
            if (operation.target().equals(election.leaderId())) {
                observation.transferSucceeded();
                operation.result().complete(operation.target());
                active = null;
                return true;
            }
            if (election.leaderId() != null && !operation.target().equals(election.leaderId())) {
                fail(Reason.LEADERSHIP_CHANGED);
                return true;
            }
        }
        if (operation.due(now)) {
            fail(Reason.TIMEOUT);
            return true;
        }
        if (election.role() != ReplicaRole.LEADER || !operation.catchingUp()) {
            return false;
        }
        if (!changes.canTransferLeadership()) {
            fail(Reason.MEMBERSHIP_CHANGE_IN_PROGRESS);
            return true;
        }
        if (!leader.caughtUp(operation.target(), operation.barrier())) {
            return false;
        }
        operation.sent();
        peers.timeoutNow(operation.target(), election.currentTerm(), operation.barrier());
        return true;
    }

    void stop(Throwable cause) {
        if (active != null) {
            observation.transferFailed();
            active.result().completeExceptionally(cause);
            active = null;
        }
    }

    java.util.Map<String, Long> barriers() {
        return active == null ? java.util.Map.of()
                : java.util.Map.of(active.target().value(), active.barrier());
    }

    private void fail(Reason reason) {
        stop(new RuntimeFailure(reason));
    }

    private void reject(ReplicaInbox.Transfer request, Reason reason) {
        observation.transferFailed();
        request.result().completeExceptionally(new RuntimeFailure(reason));
    }
}
