package io.hyperraft.runtime.replica;

import java.time.Duration;

/**
 * Limits unresolved data publications while the previous tail is in flight.
 *
 * <p>Only the dispatcher acquires a credit, once after a successful local
 * append without quorum. A matching ACK can start a shared publication.
 * Control work or expiration releases the next batch without that ACK.
 * Duplicate replies cannot extend the deadline. No timer or thread is owned.
 */
final class PublicationCredit {
    private final long limitNanos;
    private Long acquiredAt;

    PublicationCredit(Duration heartbeat) {
        limitNanos = Math.min(heartbeat.toNanos(), Duration.ofMillis(64).toNanos());
    }

    void acquire(long now) {
        if (acquiredAt == null) {
            acquiredAt = now;
        }
    }

    boolean occupied(long now) {
        if (acquiredAt != null && now - acquiredAt >= limitNanos) {
            release();
        }
        return acquiredAt != null;
    }

    void release() {
        acquiredAt = null;
    }
}
