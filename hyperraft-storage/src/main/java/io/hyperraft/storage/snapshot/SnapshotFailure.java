package io.hyperraft.storage.snapshot;

/**
 * Typed failure at a Snapshot persistence, validation, or transfer boundary.
 */
public final class SnapshotFailure extends RuntimeException {
    public enum Reason {
        IO_FAILURE,
        CORRUPT_SNAPSHOT,
        UNSUPPORTED_VERSION,
        STALE_SNAPSHOT,
        INVALID_CHUNK
    }

    private final Reason reason;

    public SnapshotFailure(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public SnapshotFailure(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
