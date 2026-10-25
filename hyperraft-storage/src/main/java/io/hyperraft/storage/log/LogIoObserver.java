package io.hyperraft.storage.log;

import java.util.Objects;

/**
 * Receives physical segmented-log I/O facts after their owning operation.
 *
 * <p>Callbacks are observational and cannot change durability or error
 * propagation. FileLogStorage wraps the supplied observer once to isolate
 * callback failures from storage operations.
 */
public interface LogIoObserver {
    LogIoObserver DISABLED = new LogIoObserver() {};

    /**
     * Finite physical target categories; never a file name or log index label.
     */
    enum ForceTarget { DATA, METADATA, DIRECTORY }

    default void forced(long durationNanos) {}

    /**
     * Reports a completed force, retaining compatibility with aggregate observers.
     */
    default void forced(ForceTarget target, long durationNanos) {
        forced(durationNanos);
    }

    default void wrote(long bytes) {}

    default void rotated() {}

    default void created() {}

    default void truncated(long bytes) {}

    /**
     * Makes external observation failures non-authoritative for storage.
     */
    static LogIoObserver safe(LogIoObserver delegate) {
        Objects.requireNonNull(delegate, "delegate");
        if (delegate == DISABLED) {
            return DISABLED;
        }
        return new LogIoObserver() {
            @Override
            public void forced(long durationNanos) {
                try {
                    delegate.forced(durationNanos);
                } catch (RuntimeException ignored) {
                    // An observation cannot change a completed force.
                }
            }

            @Override
            public void forced(ForceTarget target, long durationNanos) {
                try {
                    delegate.forced(target, durationNanos);
                } catch (RuntimeException ignored) {
                    // An observation cannot change a completed force.
                }
            }

            @Override
            public void wrote(long bytes) {
                try {
                    delegate.wrote(bytes);
                } catch (RuntimeException ignored) {
                    // An observation cannot change a completed write.
                }
            }

            @Override
            public void created() {
                try {
                    delegate.created();
                } catch (RuntimeException ignored) {
                    // An observation cannot change a durable header publication.
                }
            }

            @Override
            public void rotated() {
                try {
                    delegate.rotated();
                } catch (RuntimeException ignored) {
                    // An observation cannot change a completed rotation.
                }
            }

            @Override
            public void truncated(long bytes) {
                try {
                    delegate.truncated(bytes);
                } catch (RuntimeException ignored) {
                    // An observation cannot change a completed truncate.
                }
            }
        };
    }
}
