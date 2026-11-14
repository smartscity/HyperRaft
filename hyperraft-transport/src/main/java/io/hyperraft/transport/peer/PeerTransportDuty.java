package io.hyperraft.transport.peer;

/**
 * Exposes bounded native peer work to a single external execution owner.
 *
 * <p>Concurrent or recursive poll/drain calls are rejected. Unexpected failures
 * propagate to that owner; they must not be interpreted as healthy idle work.
 * The transport retains resource ownership and closes only after active use ends.
 */
public interface PeerTransportDuty {
    /**
     * Polls at most a positive fragment allowance, returning observed receive progress.
     *
     * <p>A backpressured admission is not progress. After close this returns zero.
     */
    int poll(int fragmentLimit);

    /**
     * Attempts at most a positive publication allowance, returning terminal outcomes.
     *
     * <p>A retryable failed attempt is not progress. After close this returns zero.
     */
    int drain(int attemptLimit);

    /**
     * Returns the earliest output retry/expiry in the System.nanoTime clock domain.
     *
     * <p>Already eligible work may return a timestamp in the past. Long.MAX_VALUE
     * means no pending output. This does not predict incoming network traffic.
     */
    long nextDeadlineNanos();
}
