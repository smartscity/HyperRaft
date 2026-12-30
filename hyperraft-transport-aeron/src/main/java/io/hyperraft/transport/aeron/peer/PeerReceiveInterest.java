package io.hyperraft.transport.aeron.peer;

/**
 * Decides when a caller-driven UDP receiver must inspect its subscription.
 *
 * <p>The peer worker still invokes both native agents every turn. Their
 * progress is a positive hint only. An empty pass can skip subscription
 * work until the existing watchdog. A refused fragment, a nonempty poll
 * or a possible invocation during registration always forces another look.
 * This object belongs exclusively to one poll loop and holds no buffers.
 */
final class PeerReceiveInterest {
    private boolean drain = true;
    private long checkAt;

    /**
     * Recheck after native work or on expiry even if the invokers report
     * no work. Subtraction handles monotonic clock rollover.
     */
    boolean due(boolean progressed, long now) {
        if (!drain && !progressed && now - checkAt < 0) {
            return false;
        }
        checkAt = now + PeerDriverProgress.WATCHDOG_NANOS;
        return true;
    }

    /**
     * A zero returned count can still mean that controlled admission
     * aborted. Local offers may have driven registration synchronously.
     */
    void afterTurn(int fragments, boolean aborted, int offers) {
        drain = aborted || fragments > 0 || offers > 0;
    }
}
