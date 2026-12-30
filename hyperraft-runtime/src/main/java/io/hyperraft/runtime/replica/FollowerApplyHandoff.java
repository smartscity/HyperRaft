package io.hyperraft.runtime.replica;

import io.hyperraft.transport.peer.MessageType;
import lombok.RequiredArgsConstructor;

/**
 * Hands a forced follower prefix to the ordered State stripe once per turn.
 *
 * <p>Only the replica dispatcher touches this object. The durable log owns
 * the actual commit index. A pending notification carries neither a log
 * reference nor an ACK, so it cannot authorize a protocol decision.
 * Another replication may start before delivery, but control ingress and
 * the end of the same turn are unconditional delivery boundaries.
 */
@RequiredArgsConstructor
final class FollowerApplyHandoff implements Runnable {
    private final boolean coordinated;
    private final Runnable request;
    private boolean pending;

    /**
     * Called only by the successful persistence continuation when commit
     * advanced. Plain replicas retain their immediate scheduling order.
     */
    @Override
    public void run() {
        if (coordinated) {
            pending = true;
        } else {
            request.run();
        }
    }

    /**
     * Never let a snapshot, vote or control message overtake the signal.
     */
    void beforePeer(MessageType type) {
        if (type != MessageType.REPLICATION) {
            flush();
        }
    }

    /**
     * Clear before invoking State. A failed notification reaches the normal
     * fatal dispatcher path and cannot leak into a later incarnation.
     */
    void flush() {
        if (pending) {
            pending = false;
            request.run();
        }
    }
}
