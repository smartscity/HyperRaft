package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.FragmentAssembler;
import io.aeron.Publication;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.agrona.concurrent.UnsafeBuffer;

public final class AeronPeerTransport implements PeerTransport {
    private static final Logger LOG = Logger.getLogger(AeronPeerTransport.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final Semaphore outboundCredits;
    private final ConcurrentLinkedQueue<Outbound> outbound = new ConcurrentLinkedQueue<>();
    private final Map<Endpoint, Publication> publications = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicLong backpressuredOffers = new AtomicLong();
    private final AtomicLong outboundRejections = new AtomicLong();
    private Aeron aeron;
    private MediaDriver driver;
    private Subscription subscription;

    public AeronPeerTransport(Endpoint localEndpoint, AeronTransportConfig config) {
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        this.outboundCredits = new Semaphore(config.outboundCapacity());
    }

    @Override
    public synchronized void start(Consumer<PeerMessage> inbound, Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(executor, "executor");
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("transport already running");
        }
        try {
            if (config.embeddedDriver()) {
                driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                        .aeronDirectoryName(config.directory())
                        .threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnStart(false)
                        .dirDeleteOnShutdown(true));
            }
            aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
            subscription = aeron.addSubscription(channel(localEndpoint), config.peerStreamId());
            executor.execute(() -> poll(inbound));
        } catch (RuntimeException exception) {
            close();
            throw exception;
        }
    }

    @Override
    public synchronized CompletionStage<Void> send(Endpoint target, PeerMessage message) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(message, "message");
        if (!running.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("transport stopped"));
        }
        byte[] encoded = PeerProtocolCodec.encode(message);
        if (!outboundCredits.tryAcquire()) {
            outboundRejections.incrementAndGet();
            return CompletableFuture.failedFuture(new RejectedExecutionException(
                    "Aeron outbound queue is full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        outbound.add(new Outbound(target, new UnsafeBuffer(encoded), result,
                System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L));
        return result;
    }

    private void poll(Consumer<PeerMessage> inbound) {
        FragmentAssembler assembler = new FragmentAssembler((buffer, offset, length, header) -> {
            byte[] bytes = new byte[length];
            buffer.getBytes(offset, bytes);
            try {
                inbound.accept(PeerProtocolCodec.decode(bytes));
            } catch (IllegalArgumentException exception) {
                // A malformed datagram is rejected before Runtime sees it.
            }
        });
        try {
            while (running.get()) {
                int fragments = subscription.poll(assembler, 100);
                int attempted = outbound.size();
                for (int index = 0; index < attempted; index++) {
                    Outbound item = outbound.poll();
                    if (item == null) {
                        break;
                    }
                    offer(item);
                }
                if (fragments == 0 && attempted == 0) {
                    LockSupport.parkNanos(100_000);
                }
            }
        } catch (RuntimeException exception) {
            if (running.get()) {
                LOG.log(Level.SEVERE, "Aeron peer polling failed", exception);
                close();
            }
        }
    }

    private synchronized void offer(Outbound item) {
        if (!running.get()) {
            fail(item, new IllegalStateException("transport stopped"));
            return;
        }
        if (System.nanoTime() >= item.deadlineNanos()) {
            fail(item, new IllegalStateException("Aeron send timed out"));
            return;
        }
        try {
            Publication publication = publications.computeIfAbsent(item.target(),
                    target -> aeron.addPublication(channel(target), config.peerStreamId()));
            long position = publication.offer(item.bytes());
            if (position > 0) {
                outboundCredits.release();
                item.result().complete(null);
            } else if (position == Publication.BACK_PRESSURED) {
                backpressuredOffers.incrementAndGet();
                outbound.add(item);
            } else if (position == Publication.CLOSED
                    || position == Publication.MAX_POSITION_EXCEEDED) {
                fail(item, new IllegalStateException("Aeron publication unavailable: " + position));
            } else {
                outbound.add(item);
            }
        } catch (RuntimeException exception) {
            fail(item, exception);
        }
    }

    private void fail(Outbound item, RuntimeException exception) {
        outboundCredits.release();
        item.result().completeExceptionally(exception);
    }

    public long backpressuredOffers() {
        return backpressuredOffers.get();
    }

    public long outboundRejections() {
        return outboundRejections.get();
    }

    private static String channel(Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    @Override
    public synchronized void close() {
        if (!running.getAndSet(false)) {
            return;
        }
        Outbound item;
        while ((item = outbound.poll()) != null) {
            fail(item, new IllegalStateException("transport stopped"));
        }
        if (subscription != null) {
            subscription.close();
        }
        publications.values().forEach(Publication::close);
        publications.clear();
        if (aeron != null) {
            aeron.close();
        }
        if (driver != null) {
            driver.close();
        }
    }

    private record Outbound(Endpoint target, UnsafeBuffer bytes,
                            CompletableFuture<Void> result, long deadlineNanos) {
    }
}
