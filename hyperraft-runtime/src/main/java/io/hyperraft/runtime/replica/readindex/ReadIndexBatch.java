package io.hyperraft.runtime.replica.readindex;

import io.hyperraft.consensus.commit.Quorum;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one batch's pending reads and its correlated, distinct-voter
 * confirmations.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReadIndexBatch {
    private record Read(long deadline, CompletableFuture<Long> result) {}

    private final long createdNanos;
    private final GroupMembership membership;
    private final List<Read> reads = new ArrayList<>();
    private final Map<NodeId, Long> requests = new HashMap<>();
    private final Set<NodeId> granted = new HashSet<>();
    private long startedNanos;

    void add(long deadline, CompletableFuture<Long> result) {
        reads.add(new Read(deadline, result));
    }

    int size() {
        return reads.size();
    }

    boolean empty() {
        return reads.isEmpty();
    }

    long nextDeadlineNanos() {
        long next = Long.MAX_VALUE;
        for (Read read : reads) {
            next = Math.min(next, read.deadline());
        }
        return next;
    }

    long sealDeadlineNanos(long maxDelay) {
        return createdNanos + maxDelay;
    }

    boolean due(long now, long maxDelay) {
        return now - createdNanos >= maxDelay;
    }

    void begin(NodeId localNode, long now) {
        startedNanos = now;
        granted.add(localNode);
    }

    long startedNanos() {
        return startedNanos;
    }

    void track(NodeId peer, long requestId) {
        requests.put(peer, requestId);
    }

    boolean acknowledge(NodeId peer, long requestId, boolean success) {
        Long expected = requests.get(peer);
        if (!membership.isVoter(peer) || expected == null || expected.longValue() != requestId) {
            return false;
        }
        if (success) {
            granted.add(peer);
        }
        return true;
    }

    boolean hasQuorum() {
        return Quorum.reached(membership, granted);
    }

    int complete(long readIndex) {
        int count = reads.size();
        for (Read read : reads) {
            read.result().complete(readIndex);
        }
        reads.clear();
        return count;
    }

    int expire(long now) {
        int removed = 0;
        for (var iterator = reads.iterator(); iterator.hasNext(); ) {
            Read read = iterator.next();
            if (read.result().isCancelled() || now >= read.deadline()) {
                iterator.remove();
                removed++;
                if (!read.result().isCancelled()) {
                    read.result().completeExceptionally(new RuntimeFailure(Reason.TIMEOUT));
                }
            }
        }
        return removed;
    }

    int fail(Reason reason) {
        int count = reads.size();
        for (Read read : reads) {
            read.result().completeExceptionally(new RuntimeFailure(reason));
        }
        reads.clear();
        return count;
    }
}
