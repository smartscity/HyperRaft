package io.hyperraft.tools.concurrent;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;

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

    @Override
    public void close() {
        executor.shutdown();
        if (!Boolean.TRUE.equals(worker.get())) {
            shutdown.finish(executor);
        }
    }
}
