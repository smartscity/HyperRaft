package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import java.util.List;

/**
 * Selects the immutable pair of a submitted append when an exact prior
 * data reply has just freed both peer slots. The dispatcher invokes this
 * only after the session accepted a durable advance. No vote, cursor or
 * reservation is transferred by inspecting readiness.
 */
final class PublicationRefill {
    private PublicationRefill() {}

    /**
     * Use the correlated request as the source of the predecessor term.
     * A stale, short, overshooting or non-data reply cannot supply it.
     * All misses leave delivery to the ordinary durable replication path.
     */
    static AppendReplicationPlan prepare(LeaderPublication publication, LeaderReplicationSession.Request prior,
                                         PeerRequest<ReplicationResult> reply, LeaderReplicationSession session,
                                         long term, long committed) {
        var peer = reply.source();
        long previous = prior.sentThrough();
        var predecessor = prior.replication();
        if (!session.pairedWindow() || publication.second() == null || !prior.matches(reply.id(), term)
                || !reply.payload().success() || reply.payload().term() != term
                || reply.payload().matchIndex() != previous || committed > previous
                || !HotRefill.full(predecessor) || session.progress(peer) == null
                || session.progress(peer).matchIndex() != previous || session.hasInflight(peer)
                || !session.readyForAppend(peer, System.nanoTime()) || session.needsSnapshot(peer)
                || session.nextIndex(peer) != previous + 1) {
            return null;
        }
        var first = publication.first().entries();
        var second = publication.continuation();
        if (first.size() != HotRefill.ENTRIES || second.size() != HotRefill.ENTRIES
                || !PublicationBatchPolicy.accepts(first, term, previous)
                || !PublicationBatchPolicy.accepts(second, term, first.getLast().index())) {
            return null;
        }
        var head = new Replication(term, predecessor.leaderId(), previous,
                predecessor.entries().getLast().term(), committed, first);
        return new AppendReplicationPlan(term, List.of(new AppendReplicationPlan.Offer(peer, head)));
    }
}
