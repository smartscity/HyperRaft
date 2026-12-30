package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ElectionConfig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * A leadership epoch owns one bounded request window per effective peer.
 *
 * <p>Timeouts retransmit the same immutable request and correlation id. Slow
 * persistence must not invalidate an acknowledgement merely because a retry
 * was scheduled before the Replica owner consumed it. Retained payloads are
 * bounded by explicit request and byte limits per effective peer.
 */
final class LeaderReplicationSession {
    enum Acknowledgement {
        IGNORED, DEFERRED, ADVANCED, REWOUND, PROBING
    }

    private final LeaderReplication replication;
    private final long heartbeatInterval;
    private final long requestTimeout;
    private final Map<NodeId, PeerReplicationWindow> windows = new HashMap<>();
    private io.hyperraft.runtime.config.ReplicationWindowSettings windowSettings =
            io.hyperraft.runtime.config.ReplicationWindowSettings.defaults();
    private final PendingDurableAcknowledgements durableAcks = new PendingDurableAcknowledgements();
    private volatile Map<NodeId, ReplicationProgress> snapshot = Map.of();
    private long nextHeartbeat;
    private long refillBudget;
    @Getter(AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    private long revision;

    LeaderReplicationSession(LeaderReplication replication, ElectionConfig config) {
        this.replication = replication;
        heartbeatInterval = config.heartbeatInterval().toNanos();
        requestTimeout = Math.max(250_000_000L, heartbeatInterval * 3);
    }

    void start() {
        replication.start();
        windows.clear();
        durableAcks.clear();
        publish();
    }

    /**
     * Reconciles session ownership with the effective log configuration.
     */
    void reconfigure() {
        publish();
        windows.keySet().removeIf(peer -> !snapshot.containsKey(peer));
        durableAcks.retainPeers(snapshot.keySet());
    }

    void stop() {
        replication.stop();
        windows.clear();
        durableAcks.clear();
        snapshot = Map.of();
        revision++;
    }

    boolean heartbeatDue(long now) {
        return now >= nextHeartbeat;
    }

    void heartbeatSent(long now) {
        nextHeartbeat = now + heartbeatInterval;
    }

    void configure(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        configure(settings, false);
    }

    void configure(io.hyperraft.runtime.config.ReplicationWindowSettings settings, boolean paired) {
        if (!snapshot.isEmpty() || !windows.isEmpty()) {
            throw new IllegalStateException("replication settings are immutable while active");
        }
        windowSettings = java.util.Objects.requireNonNull(settings, "settings");
        refillBudget = HotRefill.budget(paired, settings, heartbeatInterval);
    }

    private PeerReplicationWindow window(NodeId peer) {
        return windows.computeIfAbsent(peer, ignored -> new PeerReplicationWindow(windowSettings));
    }

    boolean ready(NodeId peer, long now) {
        return !durableAcks.contains(peer) && window(peer).ready(now);
    }

    boolean readyForAppend(NodeId peer, long now) {
        return !durableAcks.contains(peer) && window(peer).canSend();
    }

    /**
     * Capture the precise outgoing request before an ACK retires it. This
     * reference alone cannot authorize a send or a vote.
     */
    Request predecessor(PeerRequest<ReplicationResult> reply) {
        var window = windows.get(reply.source());
        return refillBudget == 0 || window == null ? null : window.get(reply.id());
    }

    /**
     * A fourth slot leaves room for one outstanding predecessor. Every
     * individual reservation must still pass the live credit check.
     */
    boolean wideWindow() {
        return windowSettings.maxRequests() == 4 && windowSettings.maxBytes() >= 4 * 48 * 1024;
    }

    boolean pairedWindow() {
        return refillBudget > 0;
    }

    boolean hasInflight(NodeId peer) {
        return !window(peer).isEmpty();
    }

    /**
     * Only an actual outstanding data request can justify pacing admission.
     * A heartbeat or a peer still fetching the prior prefix cannot do so.
     */
    boolean transmitting(long tail) {
        for (var active : windows.values()) {
            if (active.carries(tail)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Inspects only a current, unconfirmed peer. No window is allocated for
     * a voter that has yet to receive a data offer.
     */
    boolean offeredThrough(NodeId peer, long term, long tail) {
        var progress = snapshot.get(peer);
        var active = windows.get(peer);
        return progress != null && progress.matchIndex() < tail && active != null
                && active.offeredThrough(term, tail);
    }

    long nextIndex(NodeId peer) {
        return window(peer).nextIndex(snapshot.get(peer).nextIndex());
    }

    /**
     * Renews one expired identity without allocating another flight.
     */
    Request retry(NodeId peer, long now) {
        var renewed = window(peer).retry(now, requestTimeout);
        if (renewed != null) {
            revision++;
        }
        return renewed;
    }

    Replication next(NodeId peer, long term, long commitIndex) {
        return replication.next(peer, term, commitIndex, readBatch(nextIndex(peer)), nextIndex(peer));
    }

    Replication next(NodeId peer, long term, long commitIndex, List<LogEntry> entries) {
        return replication.next(peer, term, commitIndex, entries, nextIndex(peer));
    }

    /**
     * Builds the second RPC of one atomic local publication on the dispatcher.
     *
     * <p>The first RPC must still end this peer's window. Its immutable last
     * entry supplies the prefix term even before the local log exposes it.
     * The second RPC carries the same published commit bound. A null result
     * leaves the ordinary durable catch-up path responsible for the suffix.
     */
    Replication continuation(NodeId peer, Replication first, List<LogEntry> next) {
        var window = windows.get(peer);
        if (window == null || !window.endsWith(first) || !window.canSend()
                || durableAcks.contains(peer) || progress(peer) == null || needsSnapshot(peer)) {
            return null;
        }
        if (first.leaderCommit() > first.prevLogIndex()
                || !PublicationBatchPolicy.accepts(first)) {
            return null;
        }
        var previous = first.entries().getLast();
        if (nextIndex(peer) != previous.index() + 1
                || !PublicationBatchPolicy.accepts(next, first.term(), previous.index())) {
            return null;
        }
        return new Replication(first.term(), first.leaderId(), previous.index(), previous.term(),
                first.leaderCommit(), next);
    }

    Replication tryNextInMemory(NodeId peer, long term, long commitIndex) {
        return window(peer).canSend()
                ? replication.tryNextInMemory(peer, term, commitIndex, nextIndex(peer)) : null;
    }

    /**
     * Inspect one additional hot batch without moving the send cursor.
     * Only the normal track operation consumes a request and byte credit.
     * An older successful offer may briefly yield its free neighbouring
     * slot, never beyond its original budget or across a retry.
     */
    HotRefill refill(NodeId peer, Replication first, long now) {
        if (refillBudget == 0 || replication.durableIndex() - first.prevLogIndex() < 2 * HotRefill.ENTRIES
                || !HotRefill.full(first) || durableAcks.contains(peer)) {
            return HotRefill.Action.SINGLE;
        }
        var active = windows.get(peer);
        if (active == null || !active.canSend() || progress(peer) == null
                || nextIndex(peer) - 1 != first.prevLogIndex()) {
            return HotRefill.Action.SINGLE;
        }
        boolean occupied = !active.isEmpty();
        if (occupied && !active.awaitingPeer(first.term(), now, requestTimeout, refillBudget)) {
            return HotRefill.Action.SINGLE;
        }
        var second = replication.tryNextInMemory(peer, first.term(), first.leaderCommit(),
                first.entries().getLast().index() + 1);
        return HotRefill.select(first, second, occupied);
    }

    List<LogEntry> readBatch(long nextIndex) {
        return replication.readBatch(nextIndex);
    }

    boolean needsSnapshot(NodeId peer) {
        return replication.needsSnapshot(peer);
    }

    void snapshotInstalled(NodeId peer, long index) {
        windows.remove(peer);
        durableAcks.remove(peer);
        replication.advance(peer, index);
        publish();
    }

    Request track(NodeId peer, long id, Replication request, long now) {
        if (durableAcks.contains(peer)) {
            throw new IllegalStateException("peer waiting for local durability");
        }
        var attempt = new Request(id, request, now + requestTimeout);
        window(peer).track(attempt);
        revision++;
        return attempt;
    }

    /**
     * Tests identity without retiring anything. Only a live data flight can
     * match, excluding ReadIndex and heartbeat responses from this path.
     */
    boolean tracksTailData(NodeId peer, long id, long term, long tail) {
        var window = windows.get(peer);
        var request = window == null ? null : window.get(id);
        return request != null && request.matches(id, term)
                && !request.replication().entries().isEmpty() && request.sentThrough() == tail;
    }

    Acknowledgement acknowledge(PeerRequest<ReplicationResult> reply, long term) {
        PeerReplicationWindow window = windows.get(reply.source());
        Request pending = window == null ? null : window.get(reply.id());
        if (pending == null || !pending.matches(reply.id(), term) || reply.payload().term() != term) {
            return Acknowledgement.IGNORED;
        }
        ReplicationResult result = reply.payload();
        if (result.success()) {
            if (result.matchIndex() < pending.previous()) {
                return Acknowledgement.IGNORED;
            }
            long acknowledged = Math.min(result.matchIndex(), pending.sentThrough());
            if (acknowledged < pending.sentThrough()) {
                window.clear();
            } else {
                window.retireThrough(acknowledged);
            }
            if (acknowledged > replication.durableIndex()) {
                durableAcks.retain(reply.source(), term, reply.id(), acknowledged);
                revision++;
                return Acknowledgement.DEFERRED;
            }
            replication.advance(reply.source(), acknowledged);
            durableAcks.discardCovered(reply.source(), term, acknowledged);
            publish();
            return Acknowledgement.ADVANCED;
        }
        window.clear();
        durableAcks.remove(reply.source());
        long original = progress(reply.source()).nextIndex();
        replication.rewind(reply.source(), pending.conflictHint(result.conflictIndex(), original));
        publish();
        return progress(reply.source()).nextIndex() > original
                ? Acknowledgement.PROBING : Acknowledgement.REWOUND;
    }

    /**
     * Promotes observed claims only after the storage owner published durability.
     */
    boolean promoteDurable(long term) {
        boolean promoted = durableAcks.promote(term, replication.durableIndex(), replication::advance);
        if (promoted) {
            publish();
        }
        return promoted;
    }

    long committableIndex(long term, long committed) {
        return replication.committableIndex(term, committed);
    }

    boolean behind(NodeId peer, long lastIndex) {
        ReplicationProgress state = snapshot.get(peer);
        return state != null && nextIndex(peer) <= lastIndex;
    }

    ReplicationProgress progress(NodeId peer) {
        return snapshot.get(peer);
    }

    long maxLag(long lastIndex) {
        long lag = 0;
        for (ReplicationProgress progress : snapshot.values()) {
            lag = Math.max(lag, Math.max(0, lastIndex - progress.matchIndex()));
        }
        return lag;
    }

    private void publish() {
        snapshot = replication.progress();
        revision++;
    }

    /**
     * One dispatch attempt. A retry preserves the logical ID and immutable
     * payload, with a fresh deadline and independent transport completion.
     * No callback on the transport thread reads or mutates the window.
     */
    @RequiredArgsConstructor(access = AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    static final class Request {
        @Getter(AccessLevel.PACKAGE)
        private final long id;
        @Getter(AccessLevel.PACKAGE)
        private final Replication replication;
        @Getter(AccessLevel.PACKAGE)
        private final long deadline;
        private CompletableFuture<Void> offer;

        void observeOffer(CompletionStage<Void> stage) {
            if (replication.entries().isEmpty()) {
                return;
            }
            try {
                offer = stage.toCompletableFuture();
            } catch (UnsupportedOperationException unavailable) {
                // A transport without an observable future cannot justify pacing.
                offer = null;
            }
        }

        boolean offered() {
            return offer != null && offer.isDone() && !offer.isCompletedExceptionally();
        }

        long previous() {
            return replication.prevLogIndex();
        }

        long sentThrough() {
            return previous() + replication.entries().size();
        }

        /**
         * Distinguishes compaction from a short log at a later speculative flight.
         *
         * <p>Only a prefix strictly beyond this request's previous index can
         * justify probing ahead. A short-log or term conflict must rewind from
         * the base of the discarded window, even if that flight started later.
         */
        long conflictHint(long conflictIndex, long windowBase) {
            return conflictIndex > 0 && conflictIndex - 1 > previous()
                    ? conflictIndex : Math.min(conflictIndex, windowBase);
        }

        boolean matches(long requestId, long currentTerm) {
            return id == requestId && replication.term() == currentTerm;
        }
    }
}
