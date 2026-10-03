package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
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

    boolean elect(long now) {
        return election.tick(now);
    }

    void receive(PeerMessage message) {
        messages.accept(message);
    }

    void append(ReplicaInbox.Append request) {
        appends.append(request);
    }

    void stop(CompletionStage<Void> pendingIo) {
        leader.stop(pendingIo);
        snapshots.stop(pendingIo);
    }

    ReplicationProgress progress(NodeId peer) {
        return leader.progress(peer);
    }
}
