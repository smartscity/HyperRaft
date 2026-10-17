package io.hyperraft.tools.concurrent;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Owns a single pool; a worker may close its own lane without waiting for
 * itself.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ManagedExecutor implements AutoCloseable {
    private final ThreadPoolExecutor executor;
    private final ShutdownPolicy shutdown;
    private final ThreadLocal<Boolean> worker;
    private final int queueCapacity;
    private final AtomicLong rejections;

    public ExecutorService executor() {
        return executor;
    }

    /**
     * Returns a non-authoritative, point-in-time bounded queue size.
     *
     * <p>Call this from diagnostics or a sampler, not a protocol hot path.
     */
    public int queuedWork() {
        return executor.getQueue().size();
    }

    /**
     * Returns the immutable task queue bound configured for this lane.
     */
    public int queueCapacity() {
        return queueCapacity;
    }

    /**
     * Returns the lifetime count of rejected submissions to this owned lane.
     */
    public long rejectedWork() {
        return rejections.get();
    }

    @Override
    public void close() {
        executor.shutdown();
        if (!Boolean.TRUE.equals(worker.get())) {
            shutdown.finish(executor);
        }
    }
}
