package io.hyperraft.runtime.precompute;

import io.hyperraft.runtime.config.AppendSettings;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;

/**
 * Owns bounded business ingress, including credits retained by the active batch.
 *
 * <p>This short monitor never executes business code. Cancellation and timeout
 * do not free active credits before the lane resolves its dependency boundary.
 */
final class PrecomputationQueue<C, R> {
    record Request<C, R>(C command, int bytes, long admitted, long deadline,
                         CompletableFuture<R> result) {}

    private final AppendSettings settings;
    private final ArrayDeque<Request<C, R>> queued = new ArrayDeque<>();
    private int count;
    private long bytes;
    private volatile long nextExpiry = Long.MAX_VALUE;
    private boolean closed;

    PrecomputationQueue(AppendSettings settings) {
        this.settings = settings;
    }

    synchronized CompletableFuture<R> offer(C command, int size, long deadline) {
        if (size < 1 || size > 32768) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("request size"));
        }
        if (closed || count == settings.capacity() || bytes + size > settings.queuedBytes()) {
            return CompletableFuture.failedFuture(new PrecomputationFailure(closed
                    ? PrecomputationFailure.Reason.STOPPED : PrecomputationFailure.Reason.BACKPRESSURE));
        }
        var result = new CompletableFuture<R>();
        result.whenComplete((ignored, failure) -> {
            if (failure instanceof CancellationException) {
                requestSweep();
            }
        });
        queued.add(new Request<>(command, size, System.nanoTime(), deadline, result));
        count++;
        bytes += size;
        nextExpiry = Math.min(nextExpiry, deadline);
        return result;
    }

    /**
     * Schedules cancellation cleanup on the owner without touching an active batch.
     */
    private synchronized void requestSweep() {
        nextExpiry = Long.MIN_VALUE;
    }

    /**
     * Expires unsent work even while a previous batch is awaiting committed apply.
     *
     * <p>The deadline hint can be early after selection. Polls before it avoid
     * traversing the queue. Credits are returned under the admission lock before
     * callbacks run outside it, so a callback can safely submit another request.
     */
    boolean expire(long now) {
        if (now < nextExpiry) {
            return false;
        }
        var expired = detachExpired(now);
        expired.forEach(request -> request.result().completeExceptionally(new PrecomputationFailure(
                PrecomputationFailure.Reason.TIMEOUT)));
        return !expired.isEmpty();
    }

    private synchronized List<Request<C, R>> detachExpired(long now) {
        var expired = new ArrayList<Request<C, R>>();
        nextExpiry = Long.MAX_VALUE;
        queued.removeIf(request -> {
            if (request.result().isDone() || now >= request.deadline()) {
                expired.add(request);
                release(request);
                return true;
            }
            nextExpiry = Math.min(nextExpiry, request.deadline());
            return false;
        });
        return expired;
    }

    List<Request<C, R>> drain(long now) {
        expire(now);
        return select(now);
    }

    private synchronized List<Request<C, R>> select(long now) {
        if (queued.isEmpty() || now >= nextExpiry) {
            return List.of();
        }
        var selected = new ArrayList<Request<C, R>>();
        int selectedBytes = 0;
        boolean full = false;
        for (Request<C, R> request : queued) {
            if (request.result().isDone()) {
                requestSweep();
                return List.of();
            }
            if (selected.size() == settings.maxEntries()
                    || selectedBytes + request.bytes() > settings.maxBytes()) {
                full = true;
                break;
            }
            selected.add(request);
            selectedBytes += request.bytes();
        }
        full |= selected.size() == settings.maxEntries() || selectedBytes == settings.maxBytes()
                || count == settings.capacity();
        if (!full && Math.max(0, now - selected.getFirst().admitted()) < settings.maxWait().toNanos()) {
            return List.of();
        }
        selected.forEach(ignored -> queued.removeFirst());
        return List.copyOf(selected);
    }

    synchronized void release(List<Request<C, R>> requests) {
        requests.forEach(this::release);
    }

    private void release(Request<C, R> request) {
        count--;
        bytes -= request.bytes();
    }

    void close() {
        List<Request<C, R>> abandoned;
        synchronized (this) {
            closed = true;
            abandoned = List.copyOf(queued);
            queued.clear();
            nextExpiry = Long.MAX_VALUE;
            release(abandoned);
        }
        abandoned.forEach(request -> request.result().completeExceptionally(
                new PrecomputationFailure(PrecomputationFailure.Reason.STOPPED)));
    }
}
