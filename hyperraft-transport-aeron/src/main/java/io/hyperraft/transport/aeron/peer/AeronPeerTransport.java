package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.observability.metric.AeronCounterSource;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.observability.metric.TransportObservationTarget;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.OutboundQueueObservationTarget;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.DrivenPeerTransport;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.peer.PeerTransportDuty;

import org.agrona.concurrent.UnsafeBuffer;

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AeronPeerTransport implements DrivenPeerTransport, AeronCounterSource,
        TransportObservationTarget, OutboundQueueObservationTarget {
    private static final Logger LOG = Logger.getLogger(AeronPeerTransport.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final AeronPeerOutbound outbound;
    private volatile AeronPeerGeneration generation;
    private volatile TransportObservation observation = TransportObservation.disabled();
    private QueueSlot outboundObservation = QueueSlot.DISABLED;

    /**
     * Attaches an inert or enabled observer before transport startup.
     */
    @Override
    public void attachObservation(TransportObservation observation) {
        synchronized (outbound) {
            if (generation != null && !generation.released()) {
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
            if (generation != null && !generation.released()) {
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
        AeronPeerGeneration observed = generation;
        Aeron connected = observed == null ? null : observed.connected();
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
        Objects.requireNonNull(executor, "executor");
        var wakeup = new AeronPeerWakeup();
        AeronPeerGeneration opened = open(inbound, wakeup::signal, AeronPeerGeneration.Mode.LEGACY);
        try {
            executor.execute(() -> poll(opened, wakeup));
        } catch (RuntimeException | Error failure) {
            opened.closeAfterFailure(failure);
            throw failure;
        }
    }

    /**
     * Opens resources for one external caller without submitting a polling task.
     */
    @Override
    public PeerTransportDuty openDuty(PeerInbound inbound, Runnable ready) {
        return open(inbound, ready, AeronPeerGeneration.Mode.DRIVEN).duty();
    }

    private AeronPeerGeneration open(PeerInbound inbound, Runnable ready, AeronPeerGeneration.Mode mode) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(ready, "ready");
        synchronized (outbound) {
            if (generation != null && (mode != AeronPeerGeneration.Mode.LEGACY
                    || !generation.legacyRestartable())) {
                throw new IllegalStateException("transport already active or generation not restartable");
            }
            AeronPeerGeneration opened = new AeronPeerGeneration(outbound, mode, outboundObservation);
            generation = opened;
            opened.open(localEndpoint, config, inbound, ready, observation);
            return opened;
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

    private void poll(AeronPeerGeneration generation, AeronPeerWakeup wakeup) {
        AeronPeerDuty opened = generation.duty();
        wakeup.bind();
        try {
            while (opened.running()) {
                int fragments = opened.poll(100);
                int settled = opened.drain(100);
                if (fragments + settled == 0) {
                    long deadline = opened.nextDeadlineNanos();
                    long wait = deadline == Long.MAX_VALUE ? 100_000
                            : Math.min(100_000, Math.max(0, deadline - System.nanoTime()));
                    wakeup.await(wait);
                }
            }
        } catch (RuntimeException | Error exception) {
            LOG.log(Level.SEVERE, "Aeron peer polling failed", exception);
            generation.closeAfterFailure(exception);
        } finally {
            wakeup.clear();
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
            if (generation != null) {
                generation.close();
            }
        }
    }

    @FunctionalInterface
    interface OfferAttempt {
        long offer(Publication publication, UnsafeBuffer bytes);
    }
}
