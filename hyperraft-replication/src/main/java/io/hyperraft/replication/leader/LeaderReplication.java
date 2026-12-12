package io.hyperraft.replication.leader;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;

import java.util.Map;
import java.util.List;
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

    public LeaderReplication(NodeId localNode, GroupMembership membership, LogStorage log) {
        this(localNode, () -> membership, log);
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
        return next(peer, term, commitIndex, batches.from(log, state.nextIndex()));
    }

    /**
     * Builds a request from a bounded batch already read on the storage worker.
     * Progress and request construction remain on the Replica owner.
     */
    public Replication next(NodeId peer, long term, long commitIndex,
                            List<LogEntry> entries) {
        reconfigure();
        return next(peer, term, commitIndex, entries, progress.require(peer).nextIndex());
    }

    /**
     * Builds from a session-owned send cursor without advancing confirmed progress.
     */
    public Replication next(NodeId peer, long term, long commitIndex,
                            List<LogEntry> entries, long nextIndex) {
        reconfigure();
        progress.require(peer);
        long prevIndex = nextIndex - 1;
        long prevTerm = log.term(prevIndex);
        return new Replication(
                term,
                localNode,
                prevIndex,
                prevTerm,
                commitIndex,
                entries);
    }

    /**
     * Reads at most one bounded replication batch; call on a shared I/O worker.
     */
    public List<LogEntry> readBatch(long nextIndex) {
        return batches.from(log, nextIndex);
    }

    /**
     * Builds directly from a memory-only durable view, including its prefix term.
     * Returns null on a cache miss; the caller retains the asynchronous fallback.
     */
    public Replication tryNextInMemory(NodeId peer, long term, long commitIndex) {
        reconfigure();
        return tryNextInMemory(peer, term, commitIndex, progress.require(peer).nextIndex());
    }

    /**
     * Captures a durable batch at the bounded window's independent send cursor.
     */
    public Replication tryNextInMemory(NodeId peer, long term, long commitIndex, long nextIndex) {
        reconfigure();
        progress.require(peer);
        return log.tryReadReplicationBatch(nextIndex, ReplicationBatch.MAX_ENTRIES, ReplicationBatch.MAX_BYTES)
                .map(batch -> new Replication(term, localNode, batch.previousIndex(),
                        batch.previousTerm(), commitIndex, batch.entries()))
                .orElse(null);
    }

    /**
     * Exposes the local durability bound used to qualify remote claims.
     */
    public long durableIndex() {
        return log.lastIndex();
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

    /**
     * Resets the speculative send cursor after a correlated rejection.
     *
     * <p>The request window already accounts for later speculative flights.
     * A forward hint can probe a retained prefix without crediting a match
     * or changing the quorum calculation.
     */
    public void rewind(NodeId peer, long conflictIndex) {
        reconfigure();
        progress.reject(peer, conflictIndex, log.boundaryIndex(), log.lastIndex());
    }

    /**
     * Finds the highest quorum-replicated index without scanning the log tail.
     *
     * <p>Replication at an index is monotonic over the index domain, including
     * both majorities of a Joint configuration. Only a candidate from the
     * current term can advance commit; older entries commit indirectly with it.
     */
    public long committableIndex(long currentTerm, long committedIndex) {
        reconfigure();
        long low = committedIndex;
        long high = log.lastIndex();
        while (low < high) {
            long distance = high - low;
            long index = low + distance / 2 + distance % 2;
            if (Quorum.reached(configured, progress.replicated(index, localNode))) {
                low = index;
            } else {
                high = index - 1;
            }
        }
        return low > committedIndex && log.term(low) == currentTerm ? low : committedIndex;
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
