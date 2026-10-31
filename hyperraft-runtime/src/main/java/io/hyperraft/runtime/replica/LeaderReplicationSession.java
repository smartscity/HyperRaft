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
 * A leadership epoch owns at most one in-flight replication request per
 * effective peer.
 *
 * <p>Timeouts retransmit the same immutable request and correlation id. Slow
 * persistence must not invalidate an acknowledgement merely because a retry
 * was scheduled before the Replica owner consumed it. Retained payloads are
 * bounded by one existing replication batch per effective peer.
 */
final class LeaderReplicationSession {
    enum Acknowledgement {
        IGNORED, DEFERRED, ADVANCED, REWOUND
    }

    private final LeaderReplication replication;
    private final long heartbeatInterval;
    private final long requestTimeout;
    private final Map<NodeId, Request> inflight = new HashMap<>();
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
        inflight.clear();
        durableAcks.clear();
        publish();
    }

    /**
     * Reconciles session ownership with the effective log configuration.
     */
    void reconfigure() {
        publish();
        inflight.keySet().removeIf(peer -> !snapshot.containsKey(peer));
        durableAcks.retainPeers(snapshot.keySet());
    }

    void stop() {
        replication.stop();
        inflight.clear();
        durableAcks.clear();
        snapshot = Map.of();
    }

    boolean heartbeatDue(long now) {
        return now >= nextHeartbeat;
    }

    void heartbeatSent(long now) {
        nextHeartbeat = now + heartbeatInterval;
    }

    boolean ready(NodeId peer, long now) {
        Request pending = inflight.get(peer);
        return !durableAcks.contains(peer) && (pending == null || now >= pending.deadline());
    }

    /**
     * A data-bearing request may supersede an empty probe at the same next index.
     * Late responses to the superseded request fail the normal request-id check.
     */
    boolean readyForAppend(NodeId peer, long now) {
        Request pending = inflight.get(peer);
        return !durableAcks.contains(peer) && (pending == null || pending.sentThrough() == pending.previous());
    }

    /**
     * Renews the retry deadline while preserving the original durable claim.
     *
     * <p>Called only by the Replica owner. The payload, term and correlation id
     * remain unchanged until a response, snapshot or leadership transition
     * releases this peer's single retained request.
     */
    Request retry(NodeId peer, long now) {
        Request pending = inflight.get(peer);
        if (pending == null || now < pending.deadline()) {
            return null;
        }
        Request renewed = new Request(pending.id(), pending.replication(), now + requestTimeout);
        inflight.put(peer, renewed);
        return renewed;
    }

    Replication next(NodeId peer, long term, long commitIndex) {
        return replication.next(peer, term, commitIndex);
    }

    Replication next(NodeId peer, long term, long commitIndex, List<LogEntry> entries) {
        return replication.next(peer, term, commitIndex, entries);
    }

    Replication tryNextInMemory(NodeId peer, long term, long commitIndex) {
        return replication.tryNextInMemory(peer, term, commitIndex);
    }

    List<LogEntry> readBatch(long nextIndex) {
        return replication.readBatch(nextIndex);
    }

    boolean needsSnapshot(NodeId peer) {
        return replication.needsSnapshot(peer);
    }

    void snapshotInstalled(NodeId peer, long index) {
        inflight.remove(peer);
        durableAcks.remove(peer);
        replication.advance(peer, index);
        publish();
    }

    void track(NodeId peer, long id, Replication request, long now) {
        Request pending = inflight.get(peer);
        if (durableAcks.contains(peer) || pending != null && pending.sentThrough() != pending.previous()) {
            throw new IllegalStateException("cannot replace an unacknowledged data batch");
        }
        inflight.put(peer, new Request(id, request, now + requestTimeout));
    }

    Acknowledgement acknowledge(PeerRequest<ReplicationResult> reply, long term) {
        Request pending = inflight.get(reply.source());
        if (pending == null || !pending.matches(reply.id(), term) || reply.payload().term() != term) {
            return Acknowledgement.IGNORED;
        }
        ReplicationResult result = reply.payload();
        if (result.success()) {
            if (result.matchIndex() < pending.previous()) {
                return Acknowledgement.IGNORED;
            }
            long acknowledged = Math.min(result.matchIndex(), pending.sentThrough());
            inflight.remove(reply.source());
            if (acknowledged > replication.durableIndex()) {
                durableAcks.retain(reply.source(), term, reply.id(), acknowledged);
                return Acknowledgement.DEFERRED;
            }
            replication.advance(reply.source(), acknowledged);
            publish();
            return Acknowledgement.ADVANCED;
        }
        inflight.remove(reply.source());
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
        return state != null && state.nextIndex() <= lastIndex;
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
