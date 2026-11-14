package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ElectionConfig;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import io.hyperraft.core.log.LogEntry;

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
        IGNORED, DEFERRED, ADVANCED, REWOUND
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
    }

    long heartbeatDeadlineNanos() {
        return nextHeartbeat;
    }

    /**
     * Reports only flights whose owner can currently execute an Append retry.
     *
     * <p>Snapshot transfer may temporarily own a peer. Its old Append flights
     * remain retained until the existing ACK, installation or epoch cleanup.
     */
    long retryDeadlineNanos(java.util.function.Predicate<NodeId> eligible) {
        long next = Long.MAX_VALUE;
        for (var entry : windows.entrySet()) {
            if (eligible.test(entry.getKey())) {
                next = Math.min(next, entry.getValue().nextDeadlineNanos());
            }
        }
        return next;
    }

    boolean heartbeatDue(long now) {
        return now >= nextHeartbeat;
    }

    void heartbeatSent(long now) {
        nextHeartbeat = now + heartbeatInterval;
    }

    void configure(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        if (!snapshot.isEmpty() || !windows.isEmpty()) {
            throw new IllegalStateException("replication settings are immutable while active");
        }
        windowSettings = java.util.Objects.requireNonNull(settings, "settings");
    }

    private PeerReplicationWindow window(NodeId peer) {
        return windows.computeIfAbsent(peer, ignored -> new PeerReplicationWindow(windowSettings));
    }

    boolean ready(NodeId peer, long now) {
        return window(peer).ready(now);
    }

    boolean readyForAppend(NodeId peer, long now) {
        return window(peer).canSend();
    }

    boolean hasInflight(NodeId peer) {
        return !window(peer).isEmpty();
    }

    long nextIndex(NodeId peer) {
        return window(peer).nextIndex(durableAcks.nextIndex(peer, snapshot.get(peer).nextIndex()));
    }

    /**
     * Renews one expired identity without allocating another flight.
     */
    Request retry(NodeId peer, long now) {
        return window(peer).retry(now, requestTimeout);
    }

    Replication next(NodeId peer, long term, long commitIndex) {
        return replication.next(peer, term, commitIndex, readBatch(nextIndex(peer)), nextIndex(peer));
    }

    Replication next(NodeId peer, long term, long commitIndex, List<LogEntry> entries) {
        return replication.next(peer, term, commitIndex, entries, nextIndex(peer));
    }

    Replication tryNextInMemory(NodeId peer, long term, long commitIndex) {
        return window(peer).canSend()
                ? replication.tryNextInMemory(peer, term, commitIndex, nextIndex(peer)) : null;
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

    void track(NodeId peer, long id, Replication request, long now) {
        window(peer).track(new Request(id, request, now + requestTimeout));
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
                return Acknowledgement.DEFERRED;
            }
            replication.advance(reply.source(), acknowledged);
            publish();
            return Acknowledgement.ADVANCED;
        }
        window.clear();
        durableAcks.remove(reply.source());
        replication.rewind(reply.source(), result.conflictIndex());
        publish();
        return Acknowledgement.REWOUND;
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
    }

    record Request(long id, Replication replication, long deadline) {
        long previous() {
            return replication.prevLogIndex();
        }

        long sentThrough() {
            return previous() + replication.entries().size();
        }

        boolean matches(long requestId, long currentTerm) {
            return id == requestId && replication.term() == currentTerm;
        }
    }
}
