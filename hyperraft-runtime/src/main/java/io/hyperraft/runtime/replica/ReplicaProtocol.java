package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.transport.peer.PeerMessage;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import java.util.concurrent.CompletionStage;

/**
 * Coordinates the four protocol flows; owns no term, vote, replication
 * progress, or I/O state.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicaProtocol {
    private final LeadershipProtocol leadership;
    private final LeaderReplicationFlow leader;
    private final FollowerSnapshotFlow snapshots;
    private final LeaderAppendFlow appends;
    private final PeerMessageDispatcher messages;
    private final MembershipChangeFlow changes;
    private final MembershipLog membership;

    void start(ElectionMetadata metadata) {
        leadership.restore(metadata);
        leader.stop();
    }

    boolean heartbeat(long now) {
        return leader.tick(now);
    }

    boolean scheduleReplication() {
        return leader.schedule();
    }

    boolean snapshotTick() {
        return snapshots.tick();
    }

    boolean snapshotInstalling() {
        return snapshots.installing();
    }

    boolean membershipTick() {
        return changes != null && changes.tick();
    }

    boolean elect(long now) {
        return leadership.tick(now);
    }

    void receive(PeerMessage message) {
        messages.accept(message);
    }

    void append(ReplicaInbox.Append request) {
        appends.append(request);
    }

    void change(ReplicaInbox.Change request) {
        changes.change(request);
    }

    void transferLeadership(ReplicaInbox.Transfer request) {
        leadership.transfer(request);
    }

    GroupMembership membership() {
        return membership.current();
    }

    MembershipView membershipView() {
        return changes.view();
    }

    void snapshotBaseline(GroupMembership configuration, long index) {
        membership.snapshotBaseline(configuration, index);
    }

    void stop(CompletionStage<Void> pendingIo, Throwable cause) {
        leadership.stop(cause);
        if (changes != null) {
            changes.stop(cause);
        }
        leader.stop(pendingIo);
        snapshots.stop(pendingIo);
    }

    void stop(CompletionStage<Void> pendingIo) {
        stop(pendingIo, new io.hyperraft.runtime.failure.RuntimeFailure(
                io.hyperraft.runtime.failure.RuntimeFailure.Reason.SERVER_STOPPED));
    }

    ReplicationProgress progress(NodeId peer) {
        return leader.progress(peer);
    }

    java.util.Map<String, Long> transferBarriers() {
        return leadership.transferBarriers();
    }
}
