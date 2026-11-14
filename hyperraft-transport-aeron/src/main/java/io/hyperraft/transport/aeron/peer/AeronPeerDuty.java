package io.hyperraft.transport.aeron.peer;

import io.aeron.ControlledFragmentAssembler;
import io.aeron.Subscription;
import io.aeron.logbuffer.ControlledFragmentHandler;
import io.aeron.logbuffer.ControlledFragmentHandler.Action;
import io.aeron.logbuffer.Header;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.peer.PeerTransportDuty;
import java.util.Objects;
import org.agrona.DirectBuffer;

/**
 * Owns bounded receive/publication work and one native caller for a peer endpoint.
 *
 * <p>The same duty serves legacy and externally driven execution. Its short state
 * gate never covers native calls or completion callbacks. Stop rejects new calls
 * and defers native release until an existing call leaves, including reentrant close.
 */
final class AeronPeerDuty implements PeerTransportDuty {
    private final ControlledPoll poller;
    private final PeerInbound inbound;
    private final AeronPeerOutbound outbound;
    private final TransportObservation observation;
    private final ControlledFragmentAssembler assembler;
    private volatile State state = State.OPEN;
    private Runnable release;
    private boolean aborted;

    private enum State {
        OPEN,
        EXECUTING,
        STOPPING,
        STOPPED
    }

    AeronPeerDuty(Subscription subscription, PeerInbound inbound, AeronPeerOutbound outbound,
            TransportObservation observation) {
        this(subscription::controlledPoll, inbound, outbound, observation);
    }

    AeronPeerDuty(ControlledPoll poller, PeerInbound inbound, AeronPeerOutbound outbound,
            TransportObservation observation) {
        this.poller = Objects.requireNonNull(poller, "poller");
        this.inbound = Objects.requireNonNull(inbound, "inbound");
        this.outbound = Objects.requireNonNull(outbound, "outbound");
        this.observation = Objects.requireNonNull(observation, "observation");
        assembler = new ControlledFragmentAssembler(this::admit);
    }

    @Override
    public int poll(int fragmentLimit) {
        requirePositive(fragmentLimit);
        if (!enter()) {
            return 0;
        }
        Throwable failure = null;
        try {
            aborted = false;
            int fragments = poller.poll(assembler, fragmentLimit);
            return aborted ? 0 : fragments;
        } catch (RuntimeException | Error cause) {
            failure = cause;
            throw cause;
        } finally {
            leave(failure);
        }
    }

    @Override
    public int drain(int attemptLimit) {
        requirePositive(attemptLimit);
        if (!enter()) {
            return 0;
        }
        Throwable failure = null;
        try {
            return outbound.drain(attemptLimit);
        } catch (RuntimeException | Error cause) {
            failure = cause;
            throw cause;
        } finally {
            leave(failure);
        }
    }

    @Override
    public long nextDeadlineNanos() {
        return running() ? outbound.nextDeadlineNanos() : Long.MAX_VALUE;
    }

    boolean running() {
        State observed = state;
        return observed == State.OPEN || observed == State.EXECUTING;
    }

    /**
     * Stops new calls and invokes native release only after the active call exits.
     *
     * <p>Release executes outside this gate. Repeated stop never duplicates release.
     */
    void stop(Runnable releaseResources) {
        Runnable closing = null;
        synchronized (this) {
            if (state == State.OPEN) {
                state = State.STOPPED;
                closing = releaseResources;
            } else if (state == State.EXECUTING) {
                state = State.STOPPING;
                release = releaseResources;
            }
        }
        if (closing != null) {
            closing.run();
        }
    }

    private synchronized boolean enter() {
        if (state == State.STOPPING || state == State.STOPPED) {
            return false;
        }
        if (state == State.EXECUTING) {
            throw new IllegalStateException("peer duty already has an active caller");
        }
        state = State.EXECUTING;
        return true;
    }

    private void leave(Throwable originalFailure) {
        Runnable closing = null;
        synchronized (this) {
            if (state == State.EXECUTING) {
                state = State.OPEN;
            } else if (state == State.STOPPING) {
                state = State.STOPPED;
                closing = release;
                release = null;
            }
        }
        if (closing != null) {
            try {
                closing.run();
            } catch (RuntimeException | Error cleanupFailure) {
                if (originalFailure == null) {
                    throw cleanupFailure;
                }
                if (originalFailure != cleanupFailure) {
                    originalFailure.addSuppressed(cleanupFailure);
                }
            }
        }
    }

    private Action admit(DirectBuffer buffer, int offset, int length, Header header) {
        byte[] bytes = new byte[length];
        buffer.getBytes(offset, bytes);
        PeerMessage message;
        try {
            message = PeerProtocolCodec.decode(bytes);
        } catch (IllegalArgumentException failure) {
            observation.decodeFailed();
            return Action.CONTINUE;
        }
        try {
            PeerAdmission admission = inbound.admit(message);
            return switch (admission) {
                case ACCEPTED, REJECTED -> {
                    observation.inbound(AeronPeerTransport.kind(message.type()), length);
                    yield Action.CONTINUE;
                }
                case STOPPED -> {
                    observation.inbound(AeronPeerTransport.kind(message.type()), length);
                    yield Action.BREAK;
                }
                case BACKPRESSURED -> {
                    observation.inboundBackpressured();
                    aborted = true;
                    yield Action.ABORT;
                }
            };
        } catch (IllegalArgumentException failure) {
            // Preserve malformed-message rejection before Runtime admission.
            return Action.CONTINUE;
        }
    }

    private static void requirePositive(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("peer duty allowance must be positive");
        }
    }

    @FunctionalInterface
    interface ControlledPoll {
        int poll(ControlledFragmentHandler handler, int fragmentLimit);
    }
}
