package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * Binds at most two original follower RPCs to one storage inspection.
 *
 * <p>The dispatcher may take only the next queued request, without waiting.
 * Current-term DATA must extend a matching durable tail. An enabled follower
 * can share that publication with an adjacent commit advance. The original
 * identities and progress limits survive handoff to the worker. The combined
 * view never goes on the wire.
 */
record FollowerAppendBatch(List<PeerRequest<Replication>> requests, Replication inspection) {
    /**
     * Eligibility for one position in a pair. An empty RPC must independently
     * require commit persistence at its original place in admission order.
     */
    enum Pairing {
        DATA_ONLY,
        WITH_COMMIT;

        boolean accepts(Replication request, long priorCommit) {
            if (!request.entries().isEmpty()) {
                return PublicationBatchPolicy.accepts(request);
            }
            return this == WITH_COMMIT && request.prevLogTerm() <= request.term()
                    && eligibleCommit(request) > priorCommit;
        }
    }

    /**
     * The ordinary path also handles conflicts, catch-up and empty probes.
     */
    static FollowerAppendBatch single(PeerRequest<Replication> request) {
        return new FollowerAppendBatch(List.of(request), request.payload());
    }

    /**
     * Requires the storage capability's memory-only durable prefix accessors.
     * A rejected or superseded candidate remains owned by the inbox.
     */
    static FollowerAppendBatch take(PeerRequest<Replication> first, LogStorage log,
                                    ReplicaInbox inbox, Pairing pairing) {
        Replication request = first.payload();
        long committed = log.commitIndex();
        if (!first.source().equals(request.leaderId()) || !pairing.accepts(request, committed)
                || request.prevLogIndex() != log.lastIndex() || request.prevLogTerm() != log.lastTerm()) {
            return single(first);
        }
        var continuation = request.entries().isEmpty() ? Pairing.DATA_ONLY : pairing;
        var adjacent = new Adjacent(first, continuation, Math.max(committed, eligibleCommit(request)));
        return inbox.takeAdjacentReplication(adjacent::matches) == null ? single(first) : adjacent.batch();
    }

    /**
     * Limits every successful response to the position actually matched by
     * its original RPC, including a heartbeat with no entries.
     */
    static long matched(Replication request) {
        return request.prevLogIndex() + request.entries().size();
    }

    /**
     * A heartbeat confirms its existing prefix without supplying a new term.
     */
    private static long matchedTerm(Replication request) {
        return request.entries().isEmpty() ? request.prevLogTerm() : request.entries().getLast().term();
    }

    /**
     * An RPC cannot publish progress beyond its own independently matched prefix.
     */
    private static long eligibleCommit(Replication request) {
        return Math.min(request.leaderCommit(), matched(request));
    }

    /**
     * Retains a decoded candidate only for this dispatcher turn. The inbox
     * rechecks its identity and control priority before transferring it.
     */
    @lombok.RequiredArgsConstructor
    private static final class Adjacent {
        private final PeerRequest<Replication> first;
        private final Pairing continuation;
        private final long priorCommit;
        private PeerRequest<Replication> second;

        /**
         * Keeps malformed input on the normal message-dispatch path.
         */
        private boolean matches(PeerMessage message) {
            if (message.type() != MessageType.REPLICATION || message.requestId() == first.id()
                    || !message.sourceNodeId().equals(first.source())) {
                return false;
            }
            Replication next;
            try {
                next = RaftPeerCodec.replication(message.payload());
            } catch (IllegalArgumentException malformed) {
                return false;
            }
            Replication previous = first.payload();
            if (!next.leaderId().equals(first.source()) || next.term() != previous.term()
                    || next.prevLogIndex() != matched(previous)
                    || next.prevLogTerm() != matchedTerm(previous)
                    || !continuation.accepts(next, priorCommit)) {
                return false;
            }
            second = new PeerRequest<>(message.sourceNodeId(), message.requestId(), next);
            return true;
        }

        /**
         * Caps each commit independently before combining it. A large first
         * commit cannot authorize application of entries from the second RPC.
         */
        private FollowerAppendBatch batch() {
            Replication a = first.payload();
            Replication b = second.payload();
            List<LogEntry> entries = new ArrayList<>(a.entries().size() + b.entries().size());
            entries.addAll(a.entries());
            entries.addAll(b.entries());
            long commit = Math.max(eligibleCommit(a), eligibleCommit(b));
            var inspection = new Replication(a.term(), a.leaderId(), a.prevLogIndex(), a.prevLogTerm(), commit, entries);
            return new FollowerAppendBatch(List.of(first, second), inspection);
        }
    }
}
