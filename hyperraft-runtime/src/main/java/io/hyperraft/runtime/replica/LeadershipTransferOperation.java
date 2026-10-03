package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import java.util.concurrent.CompletableFuture;

/**
 * One transient Leader request to hand election to a caught-up retained Voter.
 *
 * <p>The target and barrier belong to this attempt only. An Executor restart
 * or Leader change must read actual leadership again; this operation is never
 * persistent protocol truth.
 */
final class LeadershipTransferOperation {
    private enum Phase {
        CATCHING_UP,
        WAITING_FOR_LEADER
    }

    private final NodeId target;
    private final long barrier;
    private final long deadline;
    private final CompletableFuture<NodeId> result;
    private Phase phase = Phase.CATCHING_UP;

    LeadershipTransferOperation(NodeId target, long barrier, long deadline,
                                CompletableFuture<NodeId> result) {
        this.target = target;
        this.barrier = barrier;
        this.deadline = deadline;
        this.result = result;
    }

    NodeId target() {
        return target;
    }

    long barrier() {
        return barrier;
    }

    boolean due(long now) {
        return now >= deadline;
    }

    boolean catchingUp() {
        return phase == Phase.CATCHING_UP;
    }

    void sent() {
        phase = Phase.WAITING_FOR_LEADER;
    }

    CompletableFuture<NodeId> result() {
        return result;
    }
}
