package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import org.agrona.CloseHelper;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongSupplier;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Owns bounded accepted sends, native frame leases and publication completion.
 *
 * <p>Its monitor also serializes the enclosing transport's lifecycle. Send,
 * drain and close use that single lock order; a completion callback may reenter
 * admission or close. Cancellation of a returned future does not abandon an
 * accepted frame or return its lease before publication becomes terminal.
 */
final class AeronPeerOutbound implements AutoCloseable {
    private static final long RETRY_NANOS = 100_000;
    private final AeronTransportConfig config;
    private final AeronFrameSender sender;
    private final LongSupplier clock;
    private final PriorityQueue<PendingSend> queue = new PriorityQueue<>(Comparator
            .comparingLong(PendingSend::nextAttemptNanos).thenComparingLong(PendingSend::order));
    private final Map<Endpoint, Publication> publications = new HashMap<>();
    private int remainingCapacity;
    private Aeron aeron;
    private DirectFramePool pool;
    private TransportObservation observation = TransportObservation.disabled();
    private QueueSlot queueObservation = QueueSlot.DISABLED;
    private Runnable ready = () -> {};
    private long nextOrder;

    AeronPeerOutbound(AeronTransportConfig config, AeronFrameSender sender) {
        this(config, sender, System::nanoTime);
    }

    AeronPeerOutbound(AeronTransportConfig config, AeronFrameSender sender, LongSupplier clock) {
        this.config = Objects.requireNonNull(config, "config");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.clock = Objects.requireNonNull(clock, "clock");
        remainingCapacity = config.outboundCapacity();
    }

    /**
     * Prepares bounded native storage before the transport accepts sends.
     */
    synchronized void open(Aeron connected, TransportObservation observation,
            QueueSlot queueObservation, Runnable ready) {
        if (aeron != null) {
            throw new IllegalStateException("outbound already open");
        }
        pool = new DirectFramePool(config.outboundCapacity());
        this.observation = observation;
        this.queueObservation = queueObservation;
        this.ready = Objects.requireNonNull(ready, "ready");
        aeron = Objects.requireNonNull(connected, "connected");
    }

    /**
     * Accepts one immutable envelope under the configured count bound.
     */
    synchronized CompletionStage<Void> send(Endpoint target, PeerMessage message) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(message, "message");
        if (aeron == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("transport stopped"));
        }
        return sendEncoded(target, PeerProtocolCodec.prepare(message));
    }

    /**
     * Accepts one immutable plan using the same credits, deadlines and close lifecycle.
     */
    synchronized CompletionStage<Void> sendEncoded(Endpoint target, PeerProtocolCodec.Encoding encoding) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(encoding, "encoding");
        if (aeron == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("transport stopped"));
        }
        if (remainingCapacity == 0) {
            observation.outboundBackpressured();
            queueObservation.rejected();
            return CompletableFuture.failedFuture(
                    new RejectedExecutionException("Aeron outbound queue is full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        long now = clock.getAsLong();
        PendingSend pending = new PendingSend(target, new AeronFrameSender.Frame(encoding),
                AeronPeerTransport.kind(encoding.header().type()), result,
                now + config.sendTimeoutMillis() * 1_000_000L, now, nextOrder++);
        queue.add(pending);
        remainingCapacity--;
        queueObservation.admitted();
        try {
            ready.run();
        } catch (RuntimeException | Error failure) {
            if (queue.remove(pending)) {
                finish(pending, failure);
            } else if (failure instanceof Error error) {
                throw error;
            }
        }
        return result;
    }

    /**
     * Tries eligible sends within a positive allowance, retaining original deadlines.
     *
     * <p>The single queue orders fresh work and retries by eligibility and stable
     * admission order. Only a removed item's key changes. A retryable result owns
     * no progress credit and waits until its next opportunity, capped by expiry.
     */
    int drain(int attemptLimit) {
        if (attemptLimit < 1) {
            throw new IllegalArgumentException("publication attempt limit must be positive");
        }
        int attempted;
        synchronized (this) {
            attempted = Math.min(attemptLimit, queue.size());
        }
        int settled = 0;
        for (int index = 0; index < attempted; index++) {
            synchronized (this) {
                PendingSend pending = queue.peek();
                if (pending == null || pending.nextAttemptNanos() > clock.getAsLong()) {
                    break;
                }
                queue.remove();
                if (attempt(pending)) {
                    settled++;
                } else {
                    pending.retryAt(clock.getAsLong() + RETRY_NANOS);
                    queue.add(pending);
                }
            }
        }
        return settled;
    }

    /**
     * Reads the earliest queued opportunity without scanning blocked publications.
     */
    synchronized long nextDeadlineNanos() {
        PendingSend pending = queue.peek();
        return pending == null ? Long.MAX_VALUE : pending.nextAttemptNanos();
    }

    private boolean attempt(PendingSend pending) {
        if (aeron == null || clock.getAsLong() >= pending.deadlineNanos()) {
            finish(pending, new IllegalStateException(
                    aeron == null ? "transport stopped" : "Aeron send timed out"));
            return true;
        }
        Throwable failure = null;
        try {
            Publication publication = publications.computeIfAbsent(pending.target(),
                    target -> aeron.addPublication(AeronPeerTransport.channel(target), config.peerStreamId()));
            long position = sender.trySend(publication, pending.frame(), pool);
            if (position > 0) {
                observation.outbound(pending.kind(), pending.frame().length());
            } else if (position == Publication.CLOSED || position == Publication.MAX_POSITION_EXCEEDED) {
                failure = new IllegalStateException("Aeron publication unavailable: " + position);
            } else {
                if (position == Publication.BACK_PRESSURED) {
                    observation.outboundBackpressured();
                } else if (position == Publication.NOT_CONNECTED) {
                    observation.outboundNotConnected();
                }
                return false;
            }
        } catch (RuntimeException | Error exception) {
            failure = exception;
        }
        finish(pending, failure);
        return true;
    }

    private void finish(PendingSend pending, Throwable failure) {
        try {
            pending.frame().close();
        } catch (RuntimeException | Error exception) {
            failure = combine(failure, exception);
        } finally {
            remainingCapacity++;
        }
        try {
            queueObservation.drained();
        } catch (RuntimeException | Error exception) {
            failure = combine(failure, exception);
        }
        if (failure == null) {
            pending.result().complete(null);
        } else {
            pending.result().completeExceptionally(failure);
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    @Override
    public synchronized void close() {
        aeron = null;
        ready = () -> {};
        Throwable failure = null;
        PendingSend pending;
        while ((pending = queue.poll()) != null) {
            try {
                finish(pending, new IllegalStateException("transport stopped"));
            } catch (RuntimeException | Error exception) {
                failure = combine(failure, exception);
            }
        }
        try {
            CloseHelper.closeAll(publications.values());
        } catch (RuntimeException | Error exception) {
            failure = combine(failure, exception);
        } finally {
            publications.clear();
            if (pool != null) {
                DirectFramePool closing = pool;
                pool = null;
                try {
                    closing.close();
                } catch (RuntimeException | Error exception) {
                    failure = combine(failure, exception);
                }
            }
        }
        if (failure != null) {
            org.agrona.LangUtil.rethrowUnchecked(failure);
        }
    }

    private static Throwable combine(Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    /**
     * Retains one accepted send identity across all bounded publication retries.
     *
     * <p>Only retry eligibility mutates, and only while outside the scheduling queue.
     * The frame, completion, admission order and absolute expiry never change.
     */
    @Getter
    @Accessors(fluent = true)
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class PendingSend {
        private final Endpoint target;
        private final AeronFrameSender.Frame frame;
        private final TransportObservation.Kind kind;
        private final CompletableFuture<Void> result;
        private final long deadlineNanos;
        private long nextAttemptNanos;
        private final long order;

        private void retryAt(long next) {
            nextAttemptNanos = Math.min(deadlineNanos, next);
        }
    }
}
