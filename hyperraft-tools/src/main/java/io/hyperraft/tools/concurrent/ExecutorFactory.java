package io.hyperraft.tools.concurrent;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Shared creation template. Bounds and ownership cannot be bypassed by a
 * factory policy.
 */
public abstract class ExecutorFactory {
    public final ManagedExecutor create(ExecutorSpec specification) {
        Objects.requireNonNull(specification, "specification");
        ThreadLocal<Boolean> worker = new ThreadLocal<>();
        ThreadFactory threads = threadFactory(specification);
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(
                        specification.parallelism(),
                        specification.parallelism(),
                        0,
                        TimeUnit.MILLISECONDS,
                        new ArrayBlockingQueue<>(specification.queueCapacity()),
                        task ->
                                threads.newThread(
                                        () -> {
                                            worker.set(true);
                                            try {
                                                task.run();
                                            } finally {
                                                worker.remove();
                                            }
                                        }),
                        rejectionPolicy());
        return new ManagedExecutor(pool, specification.shutdown(), worker,
                specification.queueCapacity());
    }

    protected abstract ThreadFactory threadFactory(ExecutorSpec specification);

    protected RejectedExecutionHandler rejectionPolicy() {
        return new ThreadPoolExecutor.AbortPolicy();
    }
}
