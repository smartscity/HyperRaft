package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ReadSettings;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.LongSupplier;

/** Replica-owned ReadIndex batches; all methods run on its serial dispatcher. */
final class ReadIndexCoordinator {
    @FunctionalInterface
    interface PeerSender {
        void send(NodeId peer, long requestId, long term, long commitIndex);
    }

    private final NodeId localNode;
    private final Membership membership;
    private final ReadSettings settings;
    private final LongSupplier requestIds;
    private final PeerSender sender;
    private final ArrayDeque<Batch> queued = new ArrayDeque<>();
    private Batch open;
    private Batch active;
    private long term;
    private volatile int pendingCount;
    private volatile long roundCount;
    private volatile long batchCount;
    private volatile int lastBatchSize;
    private volatile int activeBatchSize;
    private volatile int queuedBatchCount;
    private volatile long timeoutCount;
    private volatile long invalidationCount;

    ReadIndexCoordinator(NodeId localNode, Membership membership, ReadSettings settings,
                         LongSupplier requestIds, PeerSender sender) {
        this.localNode = localNode;
        this.membership = membership;
        this.settings = settings;
        this.requestIds = requestIds;
        this.sender = sender;
    }

    void admit(long currentTerm, boolean leader, long deadlineNanos,
               CompletableFuture<Long> result, long now) {
        if (!leader) {
            result.completeExceptionally(new IllegalStateException("NOT_LEADER"));
            return;
        }
        if (now >= deadlineNanos) {
            timeoutCount++;
            result.completeExceptionally(new IllegalStateException("TIMEOUT"));
            return;
        }
        if (pendingCount > 0 && term != currentTerm) {
            invalidate("LEADERSHIP_CHANGED");
        }
        term = currentTerm;
        if (open == null) open = new Batch(now);
        open.reads.add(new PendingRead(deadlineNanos, result));
        pendingCount++;
        if (open.reads.size() >= settings.maxBatchSize()) seal();
    }

    boolean tick(long now, long currentTerm, boolean leader,
                 boolean currentTermReady, long commitIndex) {
        if (pendingCount == 0) return false;
        if (!leader || term != currentTerm) {
            invalidate(leader ? "LEADERSHIP_CHANGED" : "NOT_LEADER");
            return true;
        }
        int before = pendingCount;
        expire(open, now);
        expire(active, now);
        for (Batch batch : queued) expire(batch, now);
        queued.removeIf(batch -> batch.reads.isEmpty());
        queuedBatchCount = queued.size();
        if (open != null && open.reads.isEmpty()) open = null;
        if (active != null && active.reads.isEmpty()) active = null;
        activeBatchSize = active == null ? 0 : active.reads.size();
        if (open != null && now - open.createdNanos >= settings.maxBatchDelay().toNanos()) {
            seal();
        }
        if (active == null && currentTermReady && !queued.isEmpty()) {
            startRound(commitIndex);
            return true;
        }
        return pendingCount != before;
    }

    boolean onReplicationResult(NodeId peer, long requestId,
                                ReplicationResult result, long currentTerm,
                                long commitIndex) {
        Batch batch = active;
        if (batch == null || term != currentTerm || result.term() != term
                || !membership.isVoter(peer)) return false;
        Long expected = batch.requests.get(peer);
        if (expected == null || expected.longValue() != requestId) return false;
        if (result.success() && batch.granted.add(peer)
                && Quorum.reached(membership, batch.granted)) {
            completeBatch(batch, commitIndex);
            active = null;
            activeBatchSize = 0;
        }
        return true;
    }

    void invalidate(String reason) {
        if (pendingCount == 0) return;
        invalidationCount++;
        fail(open, reason);
        fail(active, reason);
        for (Batch batch : queued) fail(batch, reason);
        open = null;
        active = null;
        queued.clear();
        activeBatchSize = 0;
        queuedBatchCount = 0;
    }

    int pendingCount() { return pendingCount; }
    int activeBatchSize() { return activeBatchSize; }
    int queuedBatchCount() { return queuedBatchCount; }
    long roundCount() { return roundCount; }
    long batchCount() { return batchCount; }
    int lastBatchSize() { return lastBatchSize; }
    long timeoutCount() { return timeoutCount; }
    long invalidationCount() { return invalidationCount; }

    private void seal() {
        if (open == null || open.reads.isEmpty()) return;
        queued.addLast(open);
        queuedBatchCount = queued.size();
        batchCount++;
        lastBatchSize = open.reads.size();
        open = null;
    }

    private void startRound(long commitIndex) {
        active = queued.removeFirst();
        queuedBatchCount = queued.size();
        activeBatchSize = active.reads.size();
        roundCount++;
        active.granted.add(localNode);
        if (Quorum.reached(membership, active.granted)) {
            completeBatch(active, commitIndex);
            active = null;
            activeBatchSize = 0;
            return;
        }
        for (var member : membership.currentMembers()) {
            NodeId peer = member.nodeId();
            if (peer.equals(localNode)) continue;
            long requestId = requestIds.getAsLong();
            active.requests.put(peer, requestId);
            sender.send(peer, requestId, term, commitIndex);
        }
    }

    private void completeBatch(Batch batch, long readIndex) {
        for (PendingRead read : batch.reads) {
            pendingCount--;
            read.result.complete(readIndex);
        }
        batch.reads.clear();
    }

    private void expire(Batch batch, long now) {
        if (batch == null) return;
        Iterator<PendingRead> iterator = batch.reads.iterator();
        while (iterator.hasNext()) {
            PendingRead read = iterator.next();
            if (read.result.isCancelled() || now >= read.deadlineNanos) {
                iterator.remove();
                pendingCount--;
                if (!read.result.isCancelled()) {
                    timeoutCount++;
                    read.result.completeExceptionally(new IllegalStateException("TIMEOUT"));
                }
            }
        }
    }

    private void fail(Batch batch, String reason) {
        if (batch == null) return;
        for (PendingRead read : batch.reads) {
            pendingCount--;
            read.result.completeExceptionally(new IllegalStateException(reason));
        }
        batch.reads.clear();
    }

    private static final class Batch {
        private final long createdNanos;
        private final List<PendingRead> reads = new ArrayList<>();
        private final Map<NodeId, Long> requests = new HashMap<>();
        private final Set<NodeId> granted = new HashSet<>();

        private Batch(long createdNanos) { this.createdNanos = createdNanos; }
    }

    private record PendingRead(long deadlineNanos, CompletableFuture<Long> result) { }
}
