package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.ControlledFragmentAssembler;
import io.aeron.Publication;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.aeron.logbuffer.ControlledFragmentHandler.Action;
import io.hyperraft.observability.metric.AeronCounterSource;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.observability.metric.TransportObservationTarget;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.OutboundQueueObservationTarget;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.peer.internal.PairedOffer;
import io.hyperraft.transport.peer.internal.ReplicationNegotiation;

import org.agrona.concurrent.UnsafeBuffer;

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
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AeronPeerTransport implements PeerTransport, PairedOffer, ReplicationNegotiation,
        AeronCounterSource,
        TransportObservationTarget, OutboundQueueObservationTarget {
    private static final Logger LOG = Logger.getLogger(AeronPeerTransport.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final Semaphore outboundCredits;
    private final ConcurrentLinkedQueue<Outbound> outbound = new ConcurrentLinkedQueue<>();
    private final Map<Endpoint, Publication> publications = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private final OfferAttempt offerAttempt;
    private final PeerPollIdle idle = new PeerPollIdle(
            Boolean.getBoolean("hyperraft.experimental.efficientDispatch"));
    private final PeerMediaPump media = new PeerMediaPump(
            Boolean.getBoolean("hyperraft.experimental.efficientDispatch")
                    && Boolean.getBoolean("hyperraft.experimental.coordinatedWrites"));
    private volatile Aeron aeron;
    private volatile TransportObservation observation = TransportObservation.disabled();
    private QueueSlot outboundObservation = QueueSlot.DISABLED;
    private MediaDriver driver;
    private Subscription subscription;

    /**
     * Attaches an inert or enabled observer before transport startup.
     */
    @Override
    public synchronized void attachObservation(TransportObservation observation) {
        if (running.get()) {
            throw new IllegalStateException("transport observation attached after startup");
        }
        this.observation = Objects.requireNonNull(observation, "observation");
    }

    /**
     * Binds the actual bounded outbound queue without registering on the send path.
     */
    @Override
    public synchronized void attachOutboundQueue(
            java.util.function.IntFunction<QueueSlot> observationFactory) {
        if (running.get()) {
            throw new IllegalStateException("transport queue observation attached after startup");
        }
        outboundObservation = Objects.requireNonNull(observationFactory, "observationFactory")
                .apply(config.outboundCapacity());
    }

    /**
     * Reads only allowlisted driver counters from the shared CnC snapshot.
     *
     * <p>The observation worker calls this outside the Aeron poll loop.
     */
    @Override
    public void sample(SampleConsumer consumer) {
        Aeron connected = aeron;
        if (connected != null && !connected.isClosed()) {
            AeronSystemCounterAdapter.sample(connected.countersReader(), consumer);
        }
    }

    public AeronPeerTransport(Endpoint localEndpoint, AeronTransportConfig config) {
        this(localEndpoint, config, Publication::offer);
    }

    AeronPeerTransport(
            Endpoint localEndpoint, AeronTransportConfig config, OfferAttempt offerAttempt) {
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        this.offerAttempt = Objects.requireNonNull(offerAttempt, "offerAttempt");
        this.outboundCredits = new Semaphore(config.outboundCapacity());
    }

    @Override
    public synchronized void start(PeerInbound inbound, Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(executor, "executor");
        if (running.get()) {
            throw new IllegalStateException("transport already running");
        }
        try {
            var client = new Aeron.Context().aeronDirectoryName(config.directory());
            if (config.embeddedDriver()) {
                var context = new MediaDriver.Context()
                        .aeronDirectoryName(config.directory())
                        .threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnStart(false)
                        .dirDeleteOnShutdown(true);
                if (!media.select(context)) {
                    idle.observe(context);
                }
                driver = MediaDriver.launchEmbedded(context);
                media.bind(driver, client);
            }
            aeron = Aeron.connect(client);
            subscription = aeron.addSubscription(channel(localEndpoint), config.peerStreamId());
            running.set(true);
            executor.execute(() -> poll(inbound));
        } catch (RuntimeException exception) {
            if (running.get()) {
                close();
            } else {
                closeNativeResources();
            }
            throw exception;
        }
    }

    /**
     * Serializes admission only with the stop boundary and other producers.
     * The poller can register a publication or retry an offer while a different
     * peer is admitted. Native lifecycle operations never take this queue lock.
     */
    @Override
    public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(message, "message");
        synchronized (outbound) {
            return enqueue(target, message, true);
        }
    }

    /**
     * Publish two independently charged envelopes before signalling the single
     * poller. The consumer snapshots available work under the same monitor.
     * Partial admission retains the first result and rejects only the suffix.
     */
    @Override
    public PairedOffer.Results sendPair(Endpoint target, PeerMessage first, PeerMessage second) {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        synchronized (outbound) {
            var head = enqueue(target, first, false);
            try {
                return new PairedOffer.Results(head, enqueue(target, second, false));
            } catch (RuntimeException invalidTail) {
                return new PairedOffer.Results(head, CompletableFuture.failedFuture(invalidTail));
            } finally {
                idle.signal();
            }
        }
    }

    private CompletionStage<Void> enqueue(Endpoint target, PeerMessage message, boolean signal) {
        if (!running.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("transport stopped"));
        }
        if (!outboundCredits.tryAcquire()) {
            observation.outboundBackpressured();
            outboundObservation.rejected();
            return CompletableFuture.failedFuture(
                    new RejectedExecutionException("Aeron outbound queue is full"));
        }
        try {
            var bytes = new UnsafeBuffer(PeerProtocolCodec.encode(message));
            CompletableFuture<Void> result = new CompletableFuture<>();
            outboundObservation.admitted();
            outbound.add(new Outbound(target, bytes, kind(message.type()), result,
                    System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L));
            if (signal) {
                idle.signal();
            }
            return result;
        } catch (RuntimeException | Error failure) {
            outboundCredits.release();
            throw failure;
        }
    }

    /**
     * Only the single consumer calls this between offers. Every reservation is
     * then queued, including retries. Avoid traversing the linked queue each turn.
     */
    private int pendingOffers(boolean emptyPoll) {
        synchronized (outbound) {
            int count = config.outboundCapacity() - outboundCredits.availablePermits();
            idle.arm(emptyPoll && count == 0 && running.get());
            return count;
        }
    }

    private void poll(PeerInbound inbound) {
        var interest = new PeerReceiveInterest();
        boolean[] aborted = {false};
        ControlledFragmentAssembler assembler =
                new ControlledFragmentAssembler(
                        (buffer, offset, length, header) -> {
                            byte[] bytes = new byte[length];
                            buffer.getBytes(offset, bytes);
                            PeerMessage message;
                            try {
                                message = PeerProtocolCodec.decode(bytes);
                            } catch (IllegalArgumentException exception) {
                                observation.decodeFailed();
                                return Action.CONTINUE;
                            }
                            try {
                                PeerAdmission admission = inbound.admit(message);
                                return switch (admission) {
                                    case ACCEPTED, REJECTED -> {
                                        observation.inbound(kind(message.type()), length);
                                        yield Action.CONTINUE;
                                    }
                                    case STOPPED -> {
                                        observation.inbound(kind(message.type()), length);
                                        yield Action.BREAK;
                                    }
                                    case BACKPRESSURED -> {
                                        observation.inboundBackpressured();
                                        aborted[0] = true;
                                        yield Action.ABORT;
                                    }
                                };
                            } catch (IllegalArgumentException exception) {
                                // A malformed datagram is rejected before Runtime sees it.
                            }
                            return Action.CONTINUE;
                        });
        try {
            while (running.get()) {
                idle.beginTurn();
                boolean mediaProgress = media.invoked() && advanceMedia();
                aborted[0] = false;
                int fragments = 0;
                if (!media.invoked() || interest.due(mediaProgress, System.nanoTime())) {
                    fragments = subscription.controlledPoll(assembler, 100);
                }
                int attempted = pendingOffers(fragments == 0 && !aborted[0]);
                int settled = 0;
                for (int index = 0; index < attempted; index++) {
                    if (offerNext()) {
                        settled++;
                    }
                }
                if (media.invoked()) {
                    interest.afterTurn(fragments, aborted[0], attempted);
                }
                idle.afterTurn(!aborted[0] && (fragments + settled > 0
                                || mediaProgress && attempted == settled),
                        aborted[0] || attempted > settled);
            }
        } catch (RuntimeException exception) {
            if (running.get()) {
                LOG.log(Level.SEVERE, "Aeron peer polling failed", exception);
                close();
            }
        }
    }

    /**
     * Keep native invocation exclusive with registration and shutdown.
     * Inbound admission still runs outside this lifecycle monitor.
     */
    private synchronized boolean advanceMedia() {
        return running.get() && media.advance(aeron);
    }

    private synchronized boolean offerNext() {
        Outbound item = outbound.poll();
        if (item == null) {
            return false;
        }
        if (System.nanoTime() >= item.deadlineNanos()) {
            fail(item, new IllegalStateException("Aeron send timed out"));
            return true;
        }
        try {
            Publication publication =
                    publications.computeIfAbsent(
                            item.target(),
                            target -> aeron.addPublication(channel(target), config.peerStreamId()));
            long position = offerAttempt.offer(publication, item.bytes());
            if (position > 0) {
                idle.published();
                observation.outbound(item.kind(), item.bytes().capacity());
                outboundObservation.drained();
                outboundCredits.release();
                item.result().complete(null);
                return true;
            } else if (position == Publication.BACK_PRESSURED) {
                observation.outboundBackpressured();
                outbound.add(item);
            } else if (position == Publication.NOT_CONNECTED) {
                observation.outboundNotConnected();
                outbound.add(item);
            } else if (position == Publication.CLOSED
                    || position == Publication.MAX_POSITION_EXCEEDED) {
                fail(item, new IllegalStateException("Aeron publication unavailable: " + position));
                return true;
            } else {
                outbound.add(item);
            }
        } catch (RuntimeException exception) {
            fail(item, exception);
            return true;
        }
        return false;
    }

    private void fail(Outbound item, RuntimeException exception) {
        outboundObservation.drained();
        outboundCredits.release();
        item.result().completeExceptionally(exception);
    }

    private static String channel(Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    private static TransportObservation.Kind kind(MessageType type) {
        return switch (type) {
            case VOTE, VOTE_RESULT, TIMEOUT_NOW -> TransportObservation.Kind.VOTE;
            case REPLICATION, REPLICATION_RESULT -> TransportObservation.Kind.REPLICATION;
            case INSTALL_SNAPSHOT, INSTALL_SNAPSHOT_RESULT -> TransportObservation.Kind.SNAPSHOT;
        };
    }

    @Override
    public synchronized void close() {
        synchronized (outbound) {
            if (!running.getAndSet(false)) {
                return;
            }
            idle.signal();
        }
        Outbound item;
        while ((item = outbound.poll()) != null) {
            fail(item, new IllegalStateException("transport stopped"));
        }
        closeNativeResources();
    }

    private void closeNativeResources() {
        outboundObservation.close();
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

    private record Outbound(
            Endpoint target,
            UnsafeBuffer bytes,
            TransportObservation.Kind kind,
            CompletableFuture<Void> result,
            long deadlineNanos) {}

    @FunctionalInterface
    interface OfferAttempt {
        long offer(Publication publication, UnsafeBuffer bytes);
    }
}
