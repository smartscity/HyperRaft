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

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;

/**
 * Owns bounded accepted sends, native frame leases and publication completion.
 *
 * <p>Its monitor also serializes the enclosing transport's lifecycle. Send,
 * drain and close use that single lock order; a completion callback may reenter
 * admission or close. Cancellation of a returned future does not abandon an
 * accepted frame or return its lease before publication becomes terminal.
 */
final class AeronPeerOutbound implements AutoCloseable {
    private final AeronTransportConfig config;
    private final AeronFrameSender sender;
    private final ArrayDeque<PendingSend> queue = new ArrayDeque<>();
    private final Map<Endpoint, Publication> publications = new HashMap<>();
    private int remainingCapacity;
    private Aeron aeron;
    private DirectFramePool pool;
    private TransportObservation observation = TransportObservation.disabled();
    private QueueSlot queueObservation = QueueSlot.DISABLED;

    AeronPeerOutbound(AeronTransportConfig config, AeronFrameSender sender) {
        this.config = Objects.requireNonNull(config, "config");
        this.sender = Objects.requireNonNull(sender, "sender");
        remainingCapacity = config.outboundCapacity();
    }

    /**
     * Prepares bounded native storage before the transport accepts sends.
     */
    synchronized void open(Aeron connected, TransportObservation observation,
            QueueSlot queueObservation) {
        if (aeron != null) {
            throw new IllegalStateException("outbound already open");
        }
        pool = new DirectFramePool(config.outboundCapacity());
        this.observation = observation;
        this.queueObservation = queueObservation;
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
        PendingSend pending = new PendingSend(target, new AeronFrameSender.Frame(encoding),
                AeronPeerTransport.kind(encoding.header().type()), result,
                System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L);
        queue.addLast(pending);
        remainingCapacity--;
        queueObservation.admitted();
        return result;
    }

    /**
     * Tries each send present at entry once, preserving retry fairness and bounds.
     */
    int drain() {
        int attempted;
        synchronized (this) {
            attempted = queue.size();
        }
        int settled = 0;
        for (int index = 0; index < attempted; index++) {
            synchronized (this) {
                PendingSend pending = queue.pollFirst();
                if (pending == null) {
                    break;
                }
                if (attempt(pending)) {
                    settled++;
                } else {
                    queue.addLast(pending);
                }
            }
        }
        return settled;
    }

    private boolean attempt(PendingSend pending) {
        if (aeron == null || System.nanoTime() >= pending.deadlineNanos()) {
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
        Throwable failure = null;
        PendingSend pending;
        while ((pending = queue.pollFirst()) != null) {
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

    private record PendingSend(
            Endpoint target,
            AeronFrameSender.Frame frame,
            TransportObservation.Kind kind,
            CompletableFuture<Void> result,
            long deadlineNanos) {}
}
