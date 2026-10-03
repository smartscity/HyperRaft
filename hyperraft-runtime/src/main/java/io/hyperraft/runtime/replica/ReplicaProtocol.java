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
    private final ElectionFlow election;
    private final LeaderReplicationFlow leader;
    private final FollowerSnapshotFlow snapshots;
    private final LeaderAppendFlow appends;
    private final PeerMessageDispatcher messages;
    private final MembershipChangeFlow changes;
    private final MembershipLog membership;

    ReplicaProtocol(ElectionFlow election, LeaderReplicationFlow leader,
                    FollowerSnapshotFlow snapshots, LeaderAppendFlow appends,
                    PeerMessageDispatcher messages) {
        this(election, leader, snapshots, appends, messages, null, null);
    }

    void start(ElectionMetadata metadata) {
        election.restore(metadata);
        leader.stop();
    }

    boolean heartbeat(long now) {
        return leader.tick(now);
    }

    boolean snapshotTick() {
        return snapshots.tick();
    }

    boolean membershipTick() {
        return changes != null && changes.tick();
    }

    boolean elect(long now) {
        return election.tick(now);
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
}
