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
 */
final class LeaderReplicationSession {
    enum Acknowledgement {
        IGNORED, ADVANCED, REWOUND
    }

    private final LeaderReplication replication;
    private final long heartbeatInterval;
    private final long requestTimeout;
    private final Map<NodeId, Request> inflight = new HashMap<>();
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
        publish();
    }

    /**
     * Reconciles session ownership with the effective log configuration.
     */
    void reconfigure() {
        publish();
        inflight.keySet().removeIf(peer -> !snapshot.containsKey(peer));
    }

    void stop() {
        replication.stop();
        inflight.clear();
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
        return pending == null || now >= pending.deadline();
    }

    Replication next(NodeId peer, long term, long commitIndex) {
        return replication.next(peer, term, commitIndex);
    }

    Replication next(NodeId peer, long term, long commitIndex, List<LogEntry> entries) {
        return replication.next(peer, term, commitIndex, entries);
    }

    List<LogEntry> readBatch(long nextIndex) {
        return replication.readBatch(nextIndex);
    }

    boolean needsSnapshot(NodeId peer) {
        return replication.needsSnapshot(peer);
    }

    void snapshotInstalled(NodeId peer, long index) {
        inflight.remove(peer);
        replication.advance(peer, index);
        publish();
    }

    void track(NodeId peer, long id, Replication request, long now) {
        inflight.put(peer, new Request(id, request.term(), request.prevLogIndex(),
                request.prevLogIndex() + request.entries().size(), now + requestTimeout));
    }

    Acknowledgement acknowledge(PeerRequest<ReplicationResult> reply, long term) {
        Request pending = inflight.get(reply.source());
        if (pending == null || !pending.matches(reply.id(), term)) {
            return Acknowledgement.IGNORED;
        }
        inflight.remove(reply.source());
        ReplicationResult result = reply.payload();
        if (result.success()) {
            if (result.matchIndex() < pending.previous()) {
                return Acknowledgement.IGNORED;
            }
            replication.advance(reply.source(), Math.min(result.matchIndex(), pending.sentThrough()));
            publish();
            return Acknowledgement.ADVANCED;
        }
        replication.rewind(reply.source(), result.conflictIndex());
        publish();
        return Acknowledgement.REWOUND;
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

    private record Request(long id, long term, long previous, long sentThrough, long deadline) {
        boolean matches(long requestId, long currentTerm) {
            return id == requestId && term == currentTerm;
        }
    }
}
