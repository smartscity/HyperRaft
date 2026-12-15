package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.function.LongPredicate;

/**
 * Decorates only the idle, validated ACK handoff on the Replica dispatcher.
 *
 * <p>A second current-term data ACK covering the same already qualified
 * durable tail cannot qualify a later index. Observe it without a recursive
 * commit decision. The usual carrier path then rechecks priority, term,
 * admission and deadlines before offering the original candidate.
 */
record CommitCarry(LeaderAppendFlow appends, ReplicaInbox inbox, LeaderReplicationSession session,
                   ReplicaWriteTimeline timeline, ReplicaElection election) implements LongPredicate {
    @Override
    public boolean test(long candidate) {
        if (appends.needsCarrier(candidate)) {
            long term = election.currentTerm();
            var reply = inbox.takeCarryReply(head -> matchingTail(head, term, candidate));
            if (reply != null && session.acknowledge(reply, term)
                    == LeaderReplicationSession.Acknowledgement.ADVANCED) {
                timeline.record(Stage.ACK, candidate);
            }
        }
        return appends.combineOnAcknowledgement(candidate);
    }

    /**
     * ReadIndex uses the same ID allocator but owns no data window entry.
     * Leave every untracked, malformed or unrelated response in the inbox.
     */
    private PeerRequest<ReplicationResult> matchingTail(PeerMessage head, long term, long tail) {
        if (!session.tracksTailData(head.sourceNodeId(), head.requestId(), term, tail)) {
            return null;
        }
        try {
            var result = RaftPeerCodec.replicationResult(head.payload());
            if (result.success() && result.term() == term && result.matchIndex() == tail) {
                return new PeerRequest<>(head.sourceNodeId(), head.requestId(), result);
            }
        } catch (IllegalArgumentException malformed) {
            // Only the normal peer dispatcher can discard an invalid payload.
        }
        return null;
    }
}
