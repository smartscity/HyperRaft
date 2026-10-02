package io.hyperraft.replication.leader;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Group-local follower progress and current-term majority commit decisions. */
public final class LeaderReplication {
    private static final int MAX_BATCH_ENTRIES = 32;
    private static final int MAX_BATCH_BYTES = 48 * 1024;
    private final NodeId localNode;
    private final Membership membership;
    private final LogStorage log;
    private final Map<NodeId, ReplicationProgress> progress = new HashMap<>();

    public LeaderReplication(NodeId localNode, Membership membership, LogStorage log) {
        this.localNode = Objects.requireNonNull(localNode, "localNode");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.log = Objects.requireNonNull(log, "log");
    }

    public void start() {
        progress.clear();
        for (var member : membership.currentMembers()) {
            NodeId peer = member.nodeId();
            if (!peer.equals(localNode)) {
                progress.put(peer, new ReplicationProgress(peer, log.lastIndex() + 1, 0));
            }
        }
    }

    public void stop() {
        progress.clear();
    }

    public Replication next(NodeId peer, long term, long commitIndex) {
        ReplicationProgress state = requireProgress(peer);
        long prevIndex = state.nextIndex() - 1;
        long prevTerm = log.entry(prevIndex).map(LogEntry::term).orElse(0L);
        ArrayList<LogEntry> batch = new ArrayList<>();
        int bytes = 0;
        for (long index = state.nextIndex(); index <= log.lastIndex()
                && batch.size() < MAX_BATCH_ENTRIES; index++) {
            LogEntry entry = log.entry(index).orElseThrow();
            int nextBytes = entry.payload().length + 20;
            if (!batch.isEmpty() && bytes + nextBytes > MAX_BATCH_BYTES) {
                break;
            }
            batch.add(entry);
            bytes += nextBytes;
        }
        return new Replication(term, localNode, prevIndex, prevTerm,
                commitIndex, List.copyOf(batch));
    }

    public void advance(NodeId peer, long acknowledgedIndex) {
        ReplicationProgress current = requireProgress(peer);
        if (acknowledgedIndex < current.matchIndex() || acknowledgedIndex > log.lastIndex()) {
            return;
        }
        progress.put(peer, new ReplicationProgress(peer, acknowledgedIndex + 1,
                acknowledgedIndex));
    }

    public void rewind(NodeId peer, long conflictIndex) {
        ReplicationProgress current = requireProgress(peer);
        long candidate = conflictIndex > 0
                ? Math.min(current.nextIndex() - 1, conflictIndex)
                : current.nextIndex() - 1;
        long next = Math.max(current.matchIndex() + 1, Math.max(1, candidate));
        if (next < current.nextIndex()) {
            progress.put(peer, new ReplicationProgress(peer, next,
                    current.matchIndex()));
        }
    }

    public long committableIndex(long currentTerm, long committedIndex) {
        for (long index = log.lastIndex(); index > committedIndex; index--) {
            if (log.entry(index).orElseThrow().term() != currentTerm) {
                continue;
            }
            Set<NodeId> replicated = new HashSet<>();
            replicated.add(localNode);
            for (ReplicationProgress state : progress.values()) {
                if (state.matchIndex() >= index) {
                    replicated.add(state.nodeId());
                }
            }
            if (Quorum.reached(membership, replicated)) {
                return index;
            }
        }
        return committedIndex;
    }

    public Map<NodeId, ReplicationProgress> progress() {
        return Map.copyOf(progress);
    }

    private ReplicationProgress requireProgress(NodeId peer) {
        ReplicationProgress state = progress.get(peer);
        if (state == null) {
            throw new IllegalArgumentException("peer is not a follower voter: " + peer);
        }
        return state;
    }
}
