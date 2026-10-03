package io.hyperraft.core.protocol;

/**
 * Current Leader's request for a caught-up retained Voter to start election.
 *
 * <p>The peer envelope identifies the sender. A recipient must still verify
 * current leadership, term, committed membership, and its local log barrier
 * before beginning a durable self-vote.
 */
public record TimeoutNow(long term, long barrierIndex) {
    public TimeoutNow {
        if (term < 0 || barrierIndex < 0) {
            throw new IllegalArgumentException("TimeoutNow term or barrier");
        }
    }
}
