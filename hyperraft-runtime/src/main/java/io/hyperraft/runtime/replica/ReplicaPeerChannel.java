package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.peer.SnapshotPeerCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * Adapter from typed Raft payloads to the existing peer envelope and transport.
 */
final class ReplicaPeerChannel implements ReplicationSender {
    private final ReplicaTopology topology;
    private final PeerTransport transport;
    private final MembershipLog membership;
    private final ReplicaLifecycle lifecycle;
    private final boolean shareBodies = Boolean.getBoolean("hyperraft.experimental.peerFanout");
    private final Function<Replication, byte[]> encoder = RaftPeerCodec.replicationEncoder();
    private long sequence;

    ReplicaPeerChannel(ReplicaTopology topology, PeerTransport transport,
                       MembershipLog membership, ReplicaLifecycle lifecycle) {
        this.topology = topology;
        this.transport = java.util.Objects.requireNonNull(transport, "transport");
        this.membership = java.util.Objects.requireNonNull(membership, "membership");
        this.lifecycle = java.util.Objects.requireNonNull(lifecycle, "lifecycle");
    }

    void reset() {
        sequence = 0;
    }

    long nextRequestId() {
        return ++sequence;
    }

    List<NodeId> peers() {
        return membership.current().configuration().participants().stream()
                .filter(peer -> !peer.equals(topology.nodeId())).toList();
    }

    NodeId localNode() {
        return topology.nodeId();
    }

    void vote(NodeId peer, long id, Vote vote) {
        send(peer, MessageType.VOTE, id, RaftPeerCodec.encode(vote));
    }

    void voteResult(PeerRequest<?> request, VoteResult result) {
        send(request.source(), MessageType.VOTE_RESULT, request.id(), RaftPeerCodec.encode(result));
    }

    /**
     * Limits shared encoding to the current multi-peer plan. Delayed
     * continuations acquire a new sender when their own turn arrives.
     */
    ReplicationSender forPlan(AppendReplicationPlan plan) {
        return shareBodies && plan.offers().size() > 1
                ? new ReplicationFanout(this, encoder) : this;
    }

    /**
     * Returns the local transport offer. Only a correlated peer response
     * can establish remote replication progress.
     */
    @Override
    public CompletionStage<Void> replicate(NodeId peer, long id, Replication request) {
        return sendReplication(peer, id, encoder.apply(request));
    }

    CompletionStage<Void> sendReplication(NodeId peer, long id, byte[] payload) {
        return send(peer, MessageType.REPLICATION, id, payload);
    }

    void replicationResult(PeerRequest<?> request, ReplicationResult result) {
        send(request.source(), MessageType.REPLICATION_RESULT, request.id(), RaftPeerCodec.encode(result));
    }

    CompletionStage<Void> installSnapshot(NodeId peer, long id, InstallSnapshotChunk chunk) {
        return send(peer, MessageType.INSTALL_SNAPSHOT, id, SnapshotPeerCodec.encode(chunk));
    }

    void installSnapshotResult(PeerRequest<?> request, InstallSnapshotResult result) {
        send(request.source(), MessageType.INSTALL_SNAPSHOT_RESULT,
                request.id(), SnapshotPeerCodec.encode(result));
    }

    /**
     * Sends the prefix whose log term was checked against this leadership term
     * by {@link ReplicaReads#tick}. Retransmission must preserve the same term
     * even after local compaction removes that prefix from the retained log.
     */
    void confirmRead(NodeId peer, long id, long term, long commitIndex) {
        replicate(peer, id, new Replication(
                term, localNode(), commitIndex, term, commitIndex, List.of()));
    }

    /**
     * Emits the exact single-use ticket without fallback to the legacy trigger.
     */
    CompletionStage<Void> timeoutNow(io.hyperraft.core.protocol.TicketedTimeoutNow trigger) {
        return send(trigger.ticket().targetNodeId(), MessageType.TIMEOUT_NOW, nextRequestId(),
                io.hyperraft.runtime.peer.TransferPeerCodec.encode(trigger));
    }

    private CompletionStage<Void> send(NodeId peer, MessageType type, long id, byte[] payload) {
        // A synchronous callback in this turn may already have closed the lifetime.
        if (!lifecycle.running()) {
            return CompletableFuture.failedFuture(new RuntimeFailure(RuntimeFailure.Reason.SERVER_STOPPED));
        }
        var endpoint = topology.endpoints().get(peer);
        if (endpoint == null) {
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("unknown peer endpoint"));
        }
        return transport.send(endpoint, new PeerMessage(type, id, topology.clusterId(),
                topology.groupId(), localNode(), payload));
    }
}
