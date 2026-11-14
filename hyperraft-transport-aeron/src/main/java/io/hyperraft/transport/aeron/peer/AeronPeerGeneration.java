package io.hyperraft.transport.aeron.peer;

import io.aeron.Aeron;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.PeerInbound;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.agrona.CloseHelper;
import org.agrona.LangUtil;

/**
 * Owns one execution mode, native lifetime and close proof for a peer endpoint.
 *
 * <p>The outbound monitor serializes opening and resource release. A legacy task
 * captures this generation, so a queued task or late failure cannot use or close
 * a later generation. Restart requires successful native release, not task cancel.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class AeronPeerGeneration implements AutoCloseable {
    enum Mode {
        LEGACY,
        DRIVEN
    }

    private enum State {
        NEW,
        OPEN,
        STOPPING,
        CLOSED,
        RELEASE_FAILED
    }

    private final AeronPeerOutbound outbound;
    private final Mode mode;
    private final QueueSlot queueObservation;
    private State state = State.NEW;
    private volatile Aeron aeron;
    private MediaDriver driver;
    private Subscription subscription;
    private AeronPeerDuty duty;
    private Throwable releaseFailure;

    void open(Endpoint local, AeronTransportConfig config, PeerInbound inbound,
            Runnable ready, TransportObservation observation) {
        synchronized (outbound) {
            if (state != State.NEW) {
                throw new IllegalStateException("peer generation already opened or stopped");
            }
            state = State.OPEN;
            try {
                if (config.embeddedDriver()) {
                    driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                            .aeronDirectoryName(config.directory()).threadingMode(ThreadingMode.SHARED)
                            .dirDeleteOnStart(false).dirDeleteOnShutdown(true));
                }
                aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
                subscription = aeron.addSubscription(AeronPeerTransport.channel(local), config.peerStreamId());
                outbound.open(aeron, observation, queueObservation, ready);
                duty = new AeronPeerDuty(subscription, inbound, outbound, observation);
            } catch (RuntimeException | Error failure) {
                closeAfterFailure(failure);
                throw failure;
            }
        }
    }

    Aeron connected() {
        return aeron;
    }

    AeronPeerDuty duty() {
        return duty;
    }

    boolean legacyRestartable() {
        synchronized (outbound) {
            return mode == Mode.LEGACY && state == State.CLOSED;
        }
    }

    boolean released() {
        synchronized (outbound) {
            return state == State.CLOSED;
        }
    }

    @Override
    public void close() {
        synchronized (outbound) {
            if (state == State.RELEASE_FAILED) {
                LangUtil.rethrowUnchecked(releaseFailure);
            }
            if (state == State.CLOSED || state == State.STOPPING) {
                return;
            }
            state = State.STOPPING;
            Throwable failure = null;
            try {
                outbound.close();
            } catch (RuntimeException | Error cause) {
                failure = cause;
                releaseFailure = cause;
            }
            try {
                if (duty == null) {
                    releaseNative();
                } else {
                    duty.stop(this::releaseNative);
                }
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) {
                    failure = cleanup;
                } else if (failure != cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            if (failure != null) {
                LangUtil.rethrowUnchecked(failure);
            }
        }
    }

    private void releaseNative() {
        synchronized (outbound) {
            try {
                CloseHelper.closeAll(queueObservation, subscription, aeron, driver);
                state = releaseFailure == null ? State.CLOSED : State.RELEASE_FAILED;
                subscription = null;
                aeron = null;
                driver = null;
            } catch (RuntimeException | Error failure) {
                if (releaseFailure == null) {
                    releaseFailure = failure;
                }
                state = State.RELEASE_FAILED;
                throw failure;
            }
        }
    }

    void closeAfterFailure(Throwable failure) {
        try {
            close();
        } catch (RuntimeException | Error cleanup) {
            if (cleanup != failure) {
                failure.addSuppressed(cleanup);
            }
        }
    }
}
