package io.hyperraft.transport.aeron.rpc;

import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.observability.metric.QueueSlot;

import org.agrona.concurrent.UnsafeBuffer;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.ToLongFunction;

/**
 * Bounded admission and offer completion. Closing cannot strand an accepted
 * send.
 */
final class RpcOutbound implements AutoCloseable {
    private static final int MAX_OFFERS_PER_DRAIN = 64;
    private final int capacity;
    private final QueueSlot observation;
    private final ArrayDeque<Offer> pending = new ArrayDeque<>();
    private boolean accepting;
    private long pendingBytes;
    private Thread idlePoller;
    private static final long MAX_PENDING_BYTES = 64L * 1024 * 1024;

    RpcOutbound(int capacity) {
        this(capacity, QueueSlot.DISABLED);
    }

    RpcOutbound(int capacity, QueueSlot observation) {
        this.capacity = capacity;
        this.observation = observation;
    }

    synchronized void start() {
        accepting = true;
    }

    synchronized CompletionStage<Void> submit(Endpoint target, byte[] bytes, long deadline) {
        if (!accepting) {
            return CompletableFuture.failedFuture(new IllegalStateException("RPC stopped"));
        }
        if (pending.size() == capacity || bytes.length > MAX_PENDING_BYTES - pendingBytes) {
            observation.rejected();
            return CompletableFuture.failedFuture(
                    new RejectedExecutionException("RPC outbound queue full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        pendingBytes += bytes.length;
        pending.add(new Offer(target, new UnsafeBuffer(bytes), result, deadline));
        wakePoller();
        observation.admitted();
        return result;
    }

    /**
     * Arms a longer disconnected pause only while no response needs an
     * offer. A concurrent submit either prevents arming or leaves a permit
     * for the single RPC poller before it parks.
     */
    synchronized boolean armIfIdle() {
        if (!accepting || !pending.isEmpty()) {
            return false;
        }
        idlePoller = Thread.currentThread();
        return true;
    }

    /**
     * Called under the admission lock after enqueue or on close.
     */
    private void wakePoller() {
        if (idlePoller != null) {
            LockSupport.unpark(idlePoller);
            idlePoller = null;
        }
    }

    int drain(ToLongFunction<Offer> sender) {
        int count = Math.min(size(), MAX_OFFERS_PER_DRAIN);
        int completed = 0;
        for (int index = 0; index < count; index++) {
            Completion completion = offerNext(sender);
            if (completion != null) {
                completion.finish();
                completed++;
            }
        }
        return completed;
    }

    private synchronized Completion offerNext(ToLongFunction<Offer> sender) {
        Offer item = pending.poll();
        if (item == null) {
            return null;
        }
        pendingBytes -= item.bytes().capacity();
        observation.drained();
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
            pendingBytes += item.bytes().capacity();
            pending.add(item);
            observation.admitted();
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
            wakePoller();
            abandoned = new ArrayList<>(pending);
            pending.clear();
            observation.cleared(abandoned.size());
            pendingBytes = 0;
        }
        observation.close();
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
