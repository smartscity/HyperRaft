package io.hyperraft.storage.log;

import java.util.Objects;

/**
 * Captures immutable physical log choices and a borrowed encoding-buffer budget.
 *
 * <p>The caller owns writeBuffers and closes it after all borrowing logs are drained.
 * Closing one Group or failing its construction never closes this shared pool.
 */
public record FileLogStorageOptions(int segmentBytes, LogIoObserver observer,
                                    LogWriteBuffers writeBuffers) {
    public FileLogStorageOptions {
        validateSegmentBytes(segmentBytes);
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(writeBuffers, "writeBuffers");
    }

    static void validateSegmentBytes(int segmentBytes) {
        if (segmentBytes < 64 * 1024 || segmentBytes > 1024 * 1024 * 1024) {
            throw new IllegalArgumentException("segment size outside supported bounds");
        }
    }
}
