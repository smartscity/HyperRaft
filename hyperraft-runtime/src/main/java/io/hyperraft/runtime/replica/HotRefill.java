package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import java.time.Duration;

/**
 * One dispatcher decision for a durable, memory-resident suffix. A pair is
 * consumed synchronously. A yield retains neither a message nor an ACK.
 */
sealed interface HotRefill {
    int ENTRIES = 32;

    enum Action implements HotRefill {
        SINGLE,
        YIELD
    }

    /**
     * The first request remains with the caller. Only the adjacent request
     * needs to cross the decision boundary.
     */
    record Pair(Replication second) implements HotRefill {}

    /**
     * Restrict the scheduling change to two full slots. Larger windows
     * retain their existing, independently configured dispatch policy.
     */
    static long budget(boolean enabled, ReplicationWindowSettings limits, long heartbeat) {
        return enabled && limits.maxRequests() == 2 && limits.maxBytes() >= 2 * 48 * 1024
                ? Math.min(Duration.ofMillis(8).toNanos(), heartbeat / 8) : 0;
    }

    static boolean full(Replication request) {
        return request != null && request.entries().size() == ENTRIES
                && PublicationBatchPolicy.accepts(request);
    }

    /**
     * Both requests must be contiguous in the current term. A cold suffix,
     * different prefix or control entry cannot delay the first send.
     */
    static HotRefill select(Replication first, Replication second, boolean occupied) {
        if (!full(second) || second.prevLogIndex() != first.entries().getLast().index()
                || second.prevLogTerm() != first.term() || second.term() != first.term()
                || !second.leaderId().equals(first.leaderId()) || second.leaderCommit() != first.leaderCommit()) {
            return Action.SINGLE;
        }
        return occupied ? Action.YIELD : new Pair(second);
    }
}
