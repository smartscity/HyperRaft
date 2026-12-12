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
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Owns one batch's pending reads and its correlated, distinct-voter
 * confirmations.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReadIndexBatch {
    private static final long RETRY_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(100);
    private record Read(long deadline, CompletableFuture<Long> result) {}
    record Probe(long requestId, long commitIndex) {}

    private final long createdNanos;
    private final GroupMembership membership;
    private final List<Read> reads = new ArrayList<>();
    private final Map<NodeId, Probe> requests = new HashMap<>();
    private final Set<NodeId> granted = new HashSet<>();
    private long startedNanos;
    private long lastProbeNanos;

    void add(long deadline, CompletableFuture<Long> result) {
        reads.add(new Read(deadline, result));
    }

    int size() {
        return reads.size();
    }

    boolean empty() {
        return reads.isEmpty();
    }

    boolean due(long now, long maxDelay) {
        return now - createdNanos >= maxDelay;
    }

    void begin(NodeId localNode, long now) {
        startedNanos = now;
        lastProbeNanos = now;
        granted.add(localNode);
    }

    long startedNanos() {
        return startedNanos;
    }

    /**
     * Allows one retry pass per interval while live reads remain in this round.
     * A delayed dispatcher never has to replay missed intervals.
     */
    boolean beginRetryIfDue(long now) {
        if (now - lastProbeNanos < RETRY_INTERVAL_NANOS) {
            return false;
        }
        lastProbeNanos = now;
        return true;
    }

    /**
     * Reports whether the voter has already confirmed this frozen round.
     */
    boolean confirmed(NodeId peer) {
        return granted.contains(peer);
    }

    /**
     * Keeps one immutable confirmation per voter. New writes must not continually
     * invalidate a slow ACK. Only a rejection replaces this voter's original
     * prefix and correlation with a fresh probe at the latest committed index.
     */
    Probe probe(NodeId peer, long commitIndex, LongSupplier requestIds) {
        Probe probe = requests.get(peer);
        if (probe == null) {
            probe = new Probe(requestIds.getAsLong(), commitIndex);
            requests.put(peer, probe);
        }
        return probe;
    }

    boolean acknowledge(NodeId peer, long requestId, boolean success) {
        Probe expected = requests.get(peer);
        if (!membership.isVoter(peer) || expected == null || expected.requestId() != requestId) {
            return false;
        }
        if (success) {
            granted.add(peer);
        } else if (!confirmed(peer)) {
            requests.remove(peer);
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
