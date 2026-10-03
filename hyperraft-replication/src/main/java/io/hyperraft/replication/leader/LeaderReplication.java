package io.hyperraft.replication.leader;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;

import java.util.Map;
import java.util.Objects;

/**
 * Group-local follower progress and current-term majority commit decisions.
 */
public final class LeaderReplication {
    private final NodeId localNode;
    private final Membership membership;
    private final LogStorage log;
    private final ReplicationProgressTracker progress = new ReplicationProgressTracker();
    private final ReplicationBatch batches = new ReplicationBatch();

    public LeaderReplication(NodeId localNode, Membership membership, LogStorage log) {
        this.localNode = Objects.requireNonNull(localNode, "localNode");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.log = Objects.requireNonNull(log, "log");
    }

    public void start() {
        progress.start(localNode, membership, log.lastIndex());
    }

    public void stop() {
        progress.stop();
    }

    public Replication next(NodeId peer, long term, long commitIndex) {
        ReplicationProgress state = progress.require(peer);
        long prevIndex = state.nextIndex() - 1;
        long prevTerm = log.term(prevIndex);
        return new Replication(
                term,
                localNode,
                prevIndex,
                prevTerm,
                commitIndex,
                batches.from(log, state.nextIndex()));
    }

    public void advance(NodeId peer, long acknowledgedIndex) {
        progress.advance(peer, acknowledgedIndex, log.lastIndex());
    }

    /**
     * A follower requiring entries at or before the compacted boundary needs
     * InstallSnapshot before ordinary replication can resume.
     */
    public boolean needsSnapshot(NodeId peer) {
        return progress.require(peer).nextIndex() <= log.boundaryIndex();
    }

    public void rewind(NodeId peer, long conflictIndex) {
        progress.rewind(peer, conflictIndex);
    }

    public long committableIndex(long currentTerm, long committedIndex) {
        for (long index = log.lastIndex(); index > committedIndex; index--) {
            if (log.entry(index).orElseThrow().term() != currentTerm) {
                continue;
            }
            if (Quorum.reached(membership, progress.replicated(index, localNode))) {
                return index;
            }
        }
        return committedIndex;
    }

    public Map<NodeId, ReplicationProgress> progress() {
        return progress.snapshot();
    }
}
