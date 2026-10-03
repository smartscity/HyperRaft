package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.transport.peer.PeerMessage;

/** Coordinates the four protocol flows; owns no term, vote, replication progress, or I/O state. */
final class ReplicaProtocol {
    private final ElectionFlow election;
    private final LeaderReplicationFlow leader;
    private final LeaderAppendFlow appends;
    private final PeerMessageDispatcher messages;

    ReplicaProtocol(ElectionFlow election, LeaderReplicationFlow leader,
            LeaderAppendFlow appends, PeerMessageDispatcher messages) {
        this.election = election;
        this.leader = leader;
        this.appends = appends;
        this.messages = messages;
    }

    void start(ElectionMetadata metadata) {
        election.restore(metadata);
        leader.stop();
    }

    boolean tick(long now) {
        return leader.tick(now) || election.tick(now);
    }

    void receive(PeerMessage message) {
        messages.accept(message);
    }

    void append(ReplicaInbox.Append request) {
        appends.append(request);
    }

    void stop() {
        leader.stop();
    }

    ReplicationProgress progress(NodeId peer) {
        return leader.progress(peer);
    }
}
