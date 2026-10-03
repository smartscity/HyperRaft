package io.hyperraft.transport.aeron.rpc;

import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;

import lombok.RequiredArgsConstructor;

import org.agrona.concurrent.UnsafeBuffer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.ToLongFunction;

/**
 * Bounded admission and offer completion. Closing cannot strand an accepted
 * send.
 */
@RequiredArgsConstructor
final class RpcOutbound implements AutoCloseable {
    private final int capacity;
    private final ArrayDeque<Offer> pending = new ArrayDeque<>();
    private boolean accepting;

    synchronized void start() {
        accepting = true;
    }

    synchronized CompletionStage<Void> submit(Endpoint target, byte[] bytes, long deadline) {
        if (!accepting) {
            return CompletableFuture.failedFuture(new IllegalStateException("RPC stopped"));
        }
        if (pending.size() == capacity) {
            return CompletableFuture.failedFuture(
                    new RejectedExecutionException("RPC outbound queue full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        pending.add(new Offer(target, new UnsafeBuffer(bytes), result, deadline));
        return result;
    }

    int drain(ToLongFunction<Offer> sender) {
        int count = size();
        for (int index = 0; index < count; index++) {
            Completion completion = offerNext(sender);
            if (completion != null) {
                completion.finish();
            }
        }
        return count;
    }

    private synchronized Completion offerNext(ToLongFunction<Offer> sender) {
        Offer item = pending.poll();
        if (item == null) {
            return null;
        }
        if (System.nanoTime() >= item.deadline()) {
            return new Completion(item.result(), new IllegalStateException("RPC offer timed out"));
        }
        try {
            long result = sender.applyAsLong(item);
            if (result > 0) {
                return new Completion(item.result(), null);
            }
            if (result == Publication.CLOSED || result == Publication.MAX_POSITION_EXCEEDED) {
                return new Completion(
                        item.result(), new IllegalStateException("RPC publication unavailable"));
            }
            pending.add(item);
            return null;
        } catch (RuntimeException cause) {
            return new Completion(item.result(), cause);
        }
    }

    synchronized int size() {
        return pending.size();
    }

    @Override
    public void close() {
        List<Offer> abandoned;
        synchronized (this) {
            accepting = false;
            abandoned = new ArrayList<>(pending);
            pending.clear();
        }
        abandoned.forEach(
                item ->
                        item.result()
                                .completeExceptionally(
                                        new IllegalStateException("RPC stopped before offer")));
    }

    record Offer(
            Endpoint target, UnsafeBuffer bytes, CompletableFuture<Void> result, long deadline) {}

    private record Completion(CompletableFuture<Void> result, RuntimeException failure) {
        void finish() {
            if (failure == null) {
                result.complete(null);
            } else {
                result.completeExceptionally(failure);
            }
        }
    }
}
