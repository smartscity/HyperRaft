package io.hyperraft.client.request;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Owns admission credits through terminal completion, including encoding and
 * shutdown races.
 */
final class ClientRequests<E extends ClientExchange<?>> {
    private final Semaphore credits;
    private final Map<Long, E> pending = new ConcurrentHashMap<>();
    private final LongSupplier ids;
    private final Supplier<? extends RuntimeException> stopped;
    private final Supplier<? extends RuntimeException> overloaded;
    private volatile boolean accepting = true;

    ClientRequests(
            int capacity,
            LongSupplier ids,
            Supplier<? extends RuntimeException> stopped,
            Supplier<? extends RuntimeException> overloaded) {
        credits = new Semaphore(capacity);
        this.ids = ids;
        this.stopped = stopped;
        this.overloaded = overloaded;
    }

    <R, T extends ClientExchange<R>> CompletableFuture<R> submit(
            BiFunction<Long, Runnable, T> factory, java.util.function.Function<T, E> member) {
        if (!accepting) {
            return CompletableFuture.failedFuture(stopped.get());
        }
        if (!credits.tryAcquire()) {
            return CompletableFuture.failedFuture(overloaded.get());
        }
        long id;
        T exchange;
        try {
            id = ids.getAsLong();
            exchange =
                    factory.apply(
                            id,
                            () -> {
                                pending.remove(id);
                                credits.release();
                            });
        } catch (Throwable failure) {
            credits.release();
            return CompletableFuture.failedFuture(failure);
        }
        synchronized (this) {
            if (!accepting) {
                credits.release();
                return CompletableFuture.failedFuture(stopped.get());
            }
            pending.put(id, member.apply(exchange));
        }
        exchange.start();
        return exchange.result();
    }

    E find(long id) {
        return pending.get(id);
    }

    void expire(long now) {
        pending.values().forEach(exchange -> exchange.expire(now));
    }

    void failAll() {
        pending.values().forEach(ClientExchange::transportFailed);
    }

    synchronized void quiesce() {
        accepting = false;
    }

    int size() {
        return pending.size();
    }
}
