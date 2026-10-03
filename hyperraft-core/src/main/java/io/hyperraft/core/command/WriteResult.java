package io.hyperraft.core.command;

/**
 * A write acknowledged after commit and successful Leader apply.
 */
public record WriteResult(long logIndex, long term) {
    public WriteResult {
        if (logIndex < 1 || term < 1) {
            throw new IllegalArgumentException("write index and term must be positive");
        }
    }
}
