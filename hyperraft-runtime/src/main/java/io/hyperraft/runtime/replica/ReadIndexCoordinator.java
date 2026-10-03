package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.config.ReadSettings;
import java.util.ArrayDeque;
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
    private final ArrayDeque<ReadIndexBatch> queued = new ArrayDeque<>();
    private ReadIndexBatch open;
    private ReadIndexBatch active;
    private long term;
    private volatile int pendingCount;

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
            result.completeExceptionally(new RuntimeFailure(Reason.NOT_LEADER));
            return;
        }
        if (now >= deadlineNanos) {
            result.completeExceptionally(new RuntimeFailure(Reason.TIMEOUT));
            return;
        }
        if (pendingCount > 0 && term != currentTerm) {
            invalidate(Reason.LEADERSHIP_CHANGED);
        }
        term = currentTerm;
        if (open == null) {
            open = new ReadIndexBatch(now, membership);
        }
        open.add(deadlineNanos, result);
        pendingCount++;
        if (open.size() >= settings.maxBatchSize()) {
            seal();
        }
    }

    boolean tick(long now, long currentTerm, boolean leader,
            boolean currentTermReady, long commitIndex) {
        if (pendingCount == 0) {
            return false;
        }
        if (!leader || term != currentTerm) {
            invalidate(leader ? Reason.LEADERSHIP_CHANGED : Reason.NOT_LEADER);
            return true;
        }
        int before = pendingCount;
        expire(open, now);
        expire(active, now);
        for (ReadIndexBatch batch : queued) {
            expire(batch, now);
        }
        queued.removeIf(batch -> batch.empty());
        if (open != null && open.empty()) {
            open = null;
        }
        if (active != null && active.empty()) {
            active = null;
        }
        if (open != null && open.due(now, settings.maxBatchDelay().toNanos())) {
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
        ReadIndexBatch batch = active;
        if (batch == null || term != currentTerm || result.term() != term
                || !membership.isVoter(peer)) {
            return false;
        }
        if (!batch.acknowledge(peer, requestId, result.success())) {
            return false;
        }
        if (result.success() && batch.hasQuorum()) {
            completeBatch(batch, commitIndex);
            active = null;
        }
        return true;
    }

    void invalidate(Reason reason) {
        if (pendingCount == 0) {
            return;
        }
        fail(open, reason);
        fail(active, reason);
        for (ReadIndexBatch batch : queued) {
            fail(batch, reason);
        }
        open = null;
        active = null;
        queued.clear();
    }

    private void seal() {
        if (open == null || open.empty()) {
            return;
        }
        queued.addLast(open);
        open = null;
    }

    private void startRound(long commitIndex) {
        active = queued.removeFirst();
        active.begin(localNode);
        if (active.hasQuorum()) {
            completeBatch(active, commitIndex);
            active = null;
            return;
        }
        for (var member : membership.currentMembers()) {
            NodeId peer = member.nodeId();
            if (peer.equals(localNode)) {
                continue;
            }
            long requestId = requestIds.getAsLong();
            active.track(peer, requestId);
            sender.send(peer, requestId, term, commitIndex);
        }
    }

    private void completeBatch(ReadIndexBatch batch, long readIndex) {
        pendingCount -= batch.complete(readIndex);
    }

    private void expire(ReadIndexBatch batch, long now) {
        if (batch != null) {
            pendingCount -= batch.expire(now);
        }
    }

    private void fail(ReadIndexBatch batch, Reason reason) {
        if (batch != null) {
            pendingCount -= batch.fail(reason);
        }
    }
}
