package io.hyperraft.client.request;

import io.hyperraft.client.QueryFailure;
import io.hyperraft.client.WriteFailure;

import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * Keeps synchronous application continuations off the RPC poller.
 *
 * <p>Reserve one queue position before submitting each operation. Only the
 * internal future is visible to RPC code. A delivery releases its reservation
 * after dequeue and before invoking any application code, so a continuation
 * can submit another operation. Two shared workers allow one slow continuation
 * without preventing other futures from completing.
 */
public final class ClientResultDelivery implements AutoCloseable {
    private static final int MAX_QUEUED_RESULTS = 65_536;
    private final ManagedExecutor workers;
    private final Continuations continuations = new Continuations();
    private int reserved;
    private boolean closed;

    /**
     * Creates a bounded delivery lane shared by one client's RPC types.
     */
    public ClientResultDelivery(long limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("delivery limit");
        }
        int capacity = (int) Math.min(MAX_QUEUED_RESULTS, limit);
        workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-client-result", Continuations.PARALLELISM, capacity, ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    public <R> CompletionStage<R> write(Supplier<CompletionStage<R>> submit) {
        return deliver(submit,
                () -> new WriteFailure(WriteStatus.BACKPRESSURE),
                () -> new WriteFailure(WriteStatus.SERVER_STOPPED));
    }

    public <R> CompletionStage<R> query(Supplier<CompletionStage<R>> submit) {
        return deliver(submit,
                () -> new QueryFailure(QueryStatus.BACKPRESSURE),
                () -> new QueryFailure(QueryStatus.SERVER_STOPPED));
    }

    /**
     * Accepts work only if its terminal outcome has a reserved delivery slot.
     * The caller supplies the RPC type's local admission failures.
     */
    public <R> CompletableFuture<R> deliver(
            Supplier<CompletionStage<R>> submit,
            Supplier<RuntimeException> busy,
            Supplier<RuntimeException> stopped) {
        synchronized (this) {
            if (closed) {
                return CompletableFuture.failedFuture(stopped.get());
            }
            if (reserved == workers.queueCapacity() || continuations.saturatedReentry()) {
                return CompletableFuture.failedFuture(busy.get());
            }
            reserved++;
        }
        CompletableFuture<R> source;
        try {
            source = submit.get().toCompletableFuture();
        } catch (RuntimeException | Error failure) {
            release();
            throw failure;
        }
        if (source.isDone()) {
            // No caller has access to this already-terminal future yet.
            release();
            return source;
        }
        CompletableFuture<R> exposed = new CompletableFuture<>();
        exposed.whenComplete((value, failure) -> {
            if (exposed.isCancelled()) {
                source.cancel(false);
            }
        });
        source.whenComplete((value, failure) -> workers.executor().execute(() -> {
            release();
            continuations.complete(exposed, value, failure);
        }));
        return exposed;
    }

    /**
     * Tracks only workers currently invoking callbacks. When both are occupied,
     * accepting another request from either can create a self-wait cycle.
     * External callers still use the bounded queue. No callback runs under lock.
     */
    private static final class Continuations {
        static final int PARALLELISM = 2;
        private final Set<Thread> active = Collections.newSetFromMap(new IdentityHashMap<>(PARALLELISM));

        synchronized boolean saturatedReentry() {
            return active.size() == PARALLELISM && active.contains(Thread.currentThread());
        }

        <R> void complete(CompletableFuture<R> result, R value, Throwable failure) {
            synchronized (this) {
                active.add(Thread.currentThread());
            }
            try {
                if (failure == null) {
                    result.complete(value);
                } else {
                    result.completeExceptionally(failure);
                }
            } finally {
                synchronized (this) {
                    active.remove(Thread.currentThread());
                }
            }
        }
    }

    private void release() {
        synchronized (this) {
            reserved--;
            if (!closed || reserved != 0) {
                return;
            }
        }
        workers.close();
    }

    /**
     * Stops admission. A racing submission or queued result keeps the pool
     * open through the last dequeue. Never wait for workers under the lock.
     */
    @Override
    public void close() {
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            if (reserved != 0) {
                return;
            }
        }
        workers.close();
    }
}
