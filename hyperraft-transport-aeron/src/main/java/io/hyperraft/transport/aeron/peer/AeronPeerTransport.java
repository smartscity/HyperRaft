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

import org.agrona.concurrent.SleepingIdleStrategy;
import org.agrona.concurrent.UnsafeBuffer;
import org.agrona.CloseHelper;

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AeronPeerTransport implements PeerTransport, AeronCounterSource,
        TransportObservationTarget, OutboundQueueObservationTarget {
    private static final Logger LOG = Logger.getLogger(AeronPeerTransport.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final AeronPeerOutbound outbound;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Aeron aeron;
    private volatile TransportObservation observation = TransportObservation.disabled();
    private QueueSlot outboundObservation = QueueSlot.DISABLED;
    private MediaDriver driver;
    private Subscription subscription;

    /**
     * Attaches an inert or enabled observer before transport startup.
     */
    @Override
    public void attachObservation(TransportObservation observation) {
        synchronized (outbound) {
            if (running.get()) {
                throw new IllegalStateException("transport observation attached after startup");
            }
            this.observation = Objects.requireNonNull(observation, "observation");
        }
    }

    /**
     * Binds the actual bounded outbound queue without registering on the send path.
     */
    @Override
    public void attachOutboundQueue(
            java.util.function.IntFunction<QueueSlot> observationFactory) {
        synchronized (outbound) {
            if (running.get()) {
                throw new IllegalStateException("transport queue observation attached after startup");
            }
            outboundObservation = Objects.requireNonNull(observationFactory, "observationFactory")
                    .apply(config.outboundCapacity());
        }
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
        this(localEndpoint, config, new AeronFrameSender());
    }

    AeronPeerTransport(
            Endpoint localEndpoint, AeronTransportConfig config, OfferAttempt offerAttempt) {
        this(localEndpoint, config, new AeronFrameSender(offerAttempt));
    }

    AeronPeerTransport(
            Endpoint localEndpoint, AeronTransportConfig config, AeronFrameSender sender) {
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        this.outbound = new AeronPeerOutbound(config, sender);
    }

    @Override
    public void start(PeerInbound inbound, Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(executor, "executor");
        synchronized (outbound) {
            if (!running.compareAndSet(false, true)) {
                throw new IllegalStateException("transport already running");
            }
            try {
                if (config.embeddedDriver()) {
                    driver =
                            MediaDriver.launchEmbedded(
                                    new MediaDriver.Context()
                                            .aeronDirectoryName(config.directory())
                                            .threadingMode(ThreadingMode.SHARED)
                                            .dirDeleteOnStart(false)
                                            .dirDeleteOnShutdown(true));
                }
                aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
                subscription = aeron.addSubscription(channel(localEndpoint), config.peerStreamId());
                outbound.open(aeron, observation, outboundObservation);
                executor.execute(() -> poll(inbound));
            } catch (RuntimeException | Error exception) {
                close();
                throw exception;
            }
        }
    }

    @Override
    public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
        return outbound.send(target, message);
    }

    /**
     * Retains immutable payload plans in the existing bounded publication owner.
     */
    @Override
    public CompletionStage<Void> sendEncoded(Endpoint target, PeerProtocolCodec.Encoding encoding) {
        return outbound.sendEncoded(target, encoding);
    }

    private void poll(PeerInbound inbound) {
        SleepingIdleStrategy idle = new SleepingIdleStrategy(100_000);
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
                aborted[0] = false;
                int fragments = subscription.controlledPoll(assembler, 100);
                int settled = outbound.drain();
                idle.idle(aborted[0] ? 0 : fragments + settled);
            }
        } catch (RuntimeException | Error exception) {
            if (running.get()) {
                LOG.log(Level.SEVERE, "Aeron peer polling failed", exception);
                close();
            }
        }
    }

    static String channel(Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    static TransportObservation.Kind kind(MessageType type) {
        return switch (type) {
            case VOTE, VOTE_RESULT, TIMEOUT_NOW -> TransportObservation.Kind.VOTE;
            case REPLICATION, REPLICATION_RESULT -> TransportObservation.Kind.REPLICATION;
            case INSTALL_SNAPSHOT, INSTALL_SNAPSHOT_RESULT -> TransportObservation.Kind.SNAPSHOT;
        };
    }

    @Override
    public void close() {
        synchronized (outbound) {
            if (!running.getAndSet(false)) {
                return;
            }
            try {
                outbound.close();
            } finally {
                CloseHelper.closeAll(outboundObservation, subscription, aeron, driver);
            }
        }
    }

    @FunctionalInterface
    interface OfferAttempt {
        long offer(Publication publication, UnsafeBuffer bytes);
    }
}
