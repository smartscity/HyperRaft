package io.hyperraft.core.command;

/**
 * Legacy index/term metadata retained for source migration only.
 *
 * @deprecated Typed execute returns the business value declared by {@link Command};
 *             this type is no longer an execute result.
 */
@Deprecated(forRemoval = true)
public record WriteResult(long logIndex, long term) {
    public WriteResult {
        if (logIndex < 1 || term < 1) {
            throw new IllegalArgumentException("write index and term must be positive");
        }
    }
}
