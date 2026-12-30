package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.replication.follower.FollowerReplication.Decision;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * Binds at most three original follower RPCs to one storage operation.
 *
 * <p>The dispatcher authorizes a bounded contiguous prefix, without waiting.
 * Current-term DATA must extend a matching durable tail. An enabled follower
 * can share that publication with an adjacent commit advance. The original
 * identities and progress limits survive handoff to the worker. Only the first
 * request needs a retained-prefix lookup. An extension cannot replace
 * an existing entry or advance the first request’s match.
 */
record FollowerAppendBatch(List<PeerRequest<Replication>> requests) {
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
        return new FollowerAppendBatch(List.of(request));
    }

    /**
     * Requires the storage capability's memory-only durable prefix accessors.
     * A rejected or superseded candidate remains owned by the inbox.
     */
    static FollowerAppendBatch take(PeerRequest<Replication> first, LogStorage log,
                                    ReplicaInbox inbox, Pairing pairing) {
        return authorize(first, log, inbox, pairing).claim();
    }

    /**
     * Freezes the eligibility proof on the dispatcher. A follower storage
     * barrier excludes protocol mutation until the worker has returned.
     * No election or log object is captured by the claim.
     */
    static Selection authorize(PeerRequest<Replication> first, LogStorage log,
                               ReplicaInbox inbox, Pairing pairing) {
        Replication request = first.payload();
        long committed = log.commitIndex();
        if (!first.source().equals(request.leaderId()) || !pairing.accepts(request, committed)
                || request.prevLogIndex() != log.lastIndex() || request.prevLogTerm() != log.lastTerm()) {
            return () -> single(first);
        }
        var continuation = request.entries().isEmpty() ? Pairing.DATA_ONLY : pairing;
        return new Adjacent(first, continuation, Math.max(committed, eligibleCommit(request)), inbox);
    }

    /**
     * Consumed once by the exclusive owner of the follower storage command.
     */
    @FunctionalInterface
    interface Selection {
        FollowerAppendBatch claim();
    }

    /**
     * Claim one additional full DATA head behind a proven pair. The third
     * identity must be distinct from both earlier requests. Recheck control
     * work at the inbox transfer and never wait for more messages.
     */
    FollowerAppendBatch extend(ReplicaInbox inbox) {
        if (requests.size() != 2) {
            return this;
        }
        var first = requests.getFirst();
        var second = requests.getLast();
        if (!HotRefill.full(first.payload()) || !HotRefill.full(second.payload())) {
            return this;
        }
        var adjacent = new Adjacent(second, Pairing.DATA_ONLY, 0, inbox);
        var third = inbox.takeAdjacentReplication(message -> {
            if (message.requestId() == first.id()) {
                return null;
            }
            var next = adjacent.decode(message);
            return next != null && HotRefill.full(next.payload()) ? next : null;
        });
        return third == null ? this : new FollowerAppendBatch(List.of(first, second, third));
    }

    /**
     * Reuses the first decision at the write boundary. All RPCs must extend
     * the frozen durable tail. Even a heartbeat advertising a future commit
     * can only contribute the prefix that it actually confirmed.
     */
    Decision publication(Decision head, long durableTail) {
        if (requests.size() == 1) {
            return head;
        }
        Replication first = requests.getFirst().payload();
        Replication next = requests.get(1).payload();
        if (!head.accepted() || first.prevLogIndex() != durableTail
                || head.keepIndex() != durableTail || head.matchIndex() != next.prevLogIndex()
                || !head.replacement().equals(first.entries())) {
            throw new IllegalStateException("follower publication lost its authorized prefix");
        }
        long commit = Math.max(head.commitIndex(), eligibleCommit(next));
        if (requests.size() == 2) {
            return new Decision(true, matched(next), 0, durableTail,
                    concatenate(head.replacement(), next.entries()), commit);
        }
        var third = requests.getLast().payload();
        if (requests.size() != 3 || matched(next) != third.prevLogIndex()
                || matchedTerm(next) != third.prevLogTerm() || next.term() != third.term()) {
            throw new IllegalStateException("invalid third replication prefix");
        }
        var entries = new ArrayList<LogEntry>(3 * HotRefill.ENTRIES);
        entries.addAll(head.replacement());
        entries.addAll(next.entries());
        entries.addAll(third.entries());
        return new Decision(true, matched(third), 0, durableTail, entries,
                Math.max(commit, eligibleCommit(third)));
    }

    private static List<LogEntry> concatenate(List<LogEntry> first, List<LogEntry> second) {
        if (first.isEmpty()) {
            return second;
        }
        if (second.isEmpty()) {
            return first;
        }
        var entries = new ArrayList<LogEntry>(first.size() + second.size());
        entries.addAll(first);
        entries.addAll(second);
        return entries;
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
     * Decodes one head without the producer lock. Only the inbox can
     * transfer the typed request after rechecking identity and priority.
     */
    private record Adjacent(PeerRequest<Replication> first, Pairing continuation,
                            long priorCommit, ReplicaInbox inbox) implements Selection {
        @Override
        public FollowerAppendBatch claim() {
            var next = inbox.takeAdjacentReplication(this::decode);
            return next == null ? single(first) : new FollowerAppendBatch(List.of(first, next));
        }

        private PeerRequest<Replication> decode(PeerMessage message) {
            if (message.type() != MessageType.REPLICATION || message.requestId() == first.id()
                    || !message.sourceNodeId().equals(first.source())) {
                return null;
            }
            Replication next;
            try {
                next = RaftPeerCodec.replication(message.payload());
            } catch (IllegalArgumentException malformed) {
                return null;
            }
            Replication previous = first.payload();
            if (!next.leaderId().equals(first.source()) || next.term() != previous.term()
                    || next.prevLogIndex() != matched(previous)
                    || next.prevLogTerm() != matchedTerm(previous)
                    || !continuation.accepts(next, priorCommit)) {
                return null;
            }
            return new PeerRequest<>(message.sourceNodeId(), message.requestId(), next);
        }
    }
}
