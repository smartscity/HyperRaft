package io.hyperraft.runtime.precompute;

import io.hyperraft.runtime.config.AppendSettings;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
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
        queued.add(new Request<>(command, size, System.nanoTime(), deadline, result));
        count++;
        bytes += size;
        return result;
    }

    synchronized List<Request<C, R>> drain(long now) {
        var expired = new ArrayList<Request<C, R>>();
        queued.removeIf(request -> {
            if (request.result().isDone() || now >= request.deadline()) {
                expired.add(request);
                release(request);
                return true;
            }
            return false;
        });
        expired.forEach(request -> request.result().completeExceptionally(new PrecomputationFailure(
                PrecomputationFailure.Reason.TIMEOUT)));
        if (queued.isEmpty()) {
            return List.of();
        }
        var selected = new ArrayList<Request<C, R>>();
        int selectedBytes = 0;
        boolean full = false;
        for (Request<C, R> request : queued) {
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

    synchronized void close() {
        closed = true;
        queued.forEach(request -> {
            request.result().completeExceptionally(new PrecomputationFailure(
                    PrecomputationFailure.Reason.STOPPED));
            release(request);
        });
        queued.clear();
    }
}
