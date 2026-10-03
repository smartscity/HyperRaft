package io.hyperraft.replication.leader;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Group-local follower progress and current-term majority commit decisions.
 */
public final class LeaderReplication {
    private final NodeId localNode;
    private final Supplier<GroupMembership> membership;
    private final LogStorage log;
    private final ReplicationProgressTracker progress = new ReplicationProgressTracker();
    private final ReplicationBatch batches = new ReplicationBatch();
    private GroupMembership configured;

    public LeaderReplication(NodeId localNode, Membership membership, LogStorage log) {
        this(localNode, () -> membership.asGroupMembership(), log);
    }

    /**
     * Tracks both voter and learner peers from one log-backed configuration.
     */
    public LeaderReplication(NodeId localNode, Supplier<GroupMembership> membership,
                             LogStorage log) {
        this.localNode = Objects.requireNonNull(localNode, "localNode");
        this.membership = Objects.requireNonNull(membership, "membership");
        this.log = Objects.requireNonNull(log, "log");
    }

    public void start() {
        configured = membership.get();
        progress.start(localNode, configured, log.lastIndex());
    }

    public void stop() {
        progress.stop();
        configured = null;
    }

    public Replication next(NodeId peer, long term, long commitIndex) {
        reconfigure();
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
        reconfigure();
        progress.advance(peer, acknowledgedIndex, log.lastIndex());
    }

    /**
     * A follower requiring entries at or before the compacted boundary needs
     * InstallSnapshot before ordinary replication can resume.
     */
    public boolean needsSnapshot(NodeId peer) {
        reconfigure();
        return progress.require(peer).nextIndex() <= log.boundaryIndex();
    }

    public void rewind(NodeId peer, long conflictIndex) {
        reconfigure();
        progress.rewind(peer, conflictIndex);
    }

    public long committableIndex(long currentTerm, long committedIndex) {
        reconfigure();
        for (long index = log.lastIndex(); index > committedIndex; index--) {
            if (log.entry(index).orElseThrow().term() != currentTerm) {
                continue;
            }
            if (Quorum.reached(configured, progress.replicated(index, localNode))) {
                return index;
            }
        }
        return committedIndex;
    }

    public Map<NodeId, ReplicationProgress> progress() {
        reconfigure();
        return progress.snapshot();
    }

    private void reconfigure() {
        if (configured == null) {
            return;
        }
        GroupMembership current = membership.get();
        if (!current.equals(configured)) {
            progress.reconfigure(localNode, current, log.lastIndex());
            configured = current;
        }
    }
}
