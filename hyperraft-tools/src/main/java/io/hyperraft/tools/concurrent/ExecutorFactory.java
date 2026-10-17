package io.hyperraft.tools.concurrent;

import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared creation template. Bounds and ownership cannot be bypassed by a
 * factory policy.
 */
public abstract class ExecutorFactory {
    public final ManagedExecutor create(ExecutorSpec specification) {
        Objects.requireNonNull(specification, "specification");
        ThreadLocal<Boolean> worker = new ThreadLocal<>();
        AtomicLong rejections = new AtomicLong();
        ThreadFactory threads = threadFactory(specification);
        RejectedExecutionHandler rejection = rejectionPolicy();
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
                        (task, executor) -> {
                            rejections.incrementAndGet();
                            rejection.rejectedExecution(task, executor);
                        });
        return new ManagedExecutor(pool, specification.shutdown(), worker,
                specification.queueCapacity(), rejections);
    }

    protected abstract ThreadFactory threadFactory(ExecutorSpec specification);

    protected RejectedExecutionHandler rejectionPolicy() {
        return new ThreadPoolExecutor.AbortPolicy();
    }
}
