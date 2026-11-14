package io.hyperraft.server;

import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.transport.peer.DrivenPeerTransport;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerTransportDuty;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.locks.LockSupport;

/**
 * Composes bounded receive, Replica and publication duties for one peer endpoint.
 *
 * <p>The single task is shared by every hosted Group and uses the existing node
 * executor. Disk, State and client-result work retain their independent owners.
 * Exit proof is completed only after the last duty call returns. A close from
 * this task requests stop; the external lifecycle owner completes resource close.
 */
final class ProtocolShard implements PeerExecution {
    private enum State {
        NEW,
        STARTING,
        RUNNING,
        STOPPING,
        FAILED,
        CLOSED
    }

    private static final int INPUT_LIMIT = 100;
    private static final int REPLICA_LIMIT = 16;
    private static final int OUTPUT_LIMIT = 100;
    private static final long OWNER_BUDGET_NANOS = 250_000L;
    private static final long NETWORK_IDLE_NANOS = 100_000L;

    private final DrivenPeerTransport transport;
    private final ReplicaDispatcher dispatcher;
    private final Runnable retireFailedReplicas;
    private final CompletableFuture<Void> initialized = new CompletableFuture<>();
    private final CompletableFuture<Void> exited = new CompletableFuture<>();
    private final PeerTransportRelease release;
    private volatile State state = State.NEW;
    private volatile Thread initializer;
    private volatile Thread owner;
    private PeerTransportDuty duty;
    private Throwable failure;

    ProtocolShard(DrivenPeerTransport transport, ReplicaDispatcher dispatcher,
                  Runnable retireFailedReplicas) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.retireFailedReplicas = Objects.requireNonNull(retireFailedReplicas, "retireFailedReplicas");
        release = new PeerTransportRelease(transport);
    }

    @Override
    public void start(PeerInbound inbound, ExecutorService resources) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(resources, "resources");
        synchronized (this) {
            if (state != State.NEW) {
                throw new IllegalStateException("peer shard already started or stopped");
            }
            state = State.STARTING;
            initializer = Thread.currentThread();
        }
        try {
            dispatcher.open(this::wake);
            duty = transport.openDuty(inbound, this::wake);
            boolean submit;
            synchronized (this) {
                submit = state == State.STARTING;
                if (submit) {
                    state = State.RUNNING;
                }
            }
            if (submit) {
                resources.execute(this::run);
            }
        } catch (RuntimeException | Error cause) {
            fail(cause);
            throw cause;
        } finally {
            initializer = null;
            initialized.complete(null);
            synchronized (this) {
                if (state != State.RUNNING && owner == null) {
                    // A queued task must pass the same state gate before entering any duty.
                    exited.complete(null);
                }
            }
        }
    }

    private void run() {
        synchronized (this) {
            if (state != State.RUNNING) {
                exited.complete(null);
                return;
            }
            owner = Thread.currentThread();
        }
        try {
            while (state == State.RUNNING) {
                int input = duty.poll(INPUT_LIMIT);
                if (state != State.RUNNING) {
                    break;
                }
                int protocol = dispatcher.doWork(REPLICA_LIMIT, System.nanoTime() + OWNER_BUDGET_NANOS);
                if (state != State.RUNNING) {
                    break;
                }
                int output = duty.drain(OUTPUT_LIMIT);
                if (input + protocol + output == 0 && state == State.RUNNING) {
                    long now = System.nanoTime();
                    long wait = requestedWaitNanos(now, dispatcher.nextDeadlineNanos(now),
                            duty.nextDeadlineNanos());
                    if (wait > 0) {
                        LockSupport.parkNanos(this, wait);
                    }
                }
                if (Thread.currentThread().isInterrupted() && state == State.RUNNING) {
                    throw new IllegalStateException("peer shard execution interrupted");
                }
            }
        } catch (RuntimeException | Error cause) {
            fail(cause);
        } finally {
            try {
                dispatcher.close();
            } catch (RuntimeException | Error cause) {
                recordFailure(cause);
            } finally {
                owner = null;
                exited.complete(null);
            }
        }
    }

    /**
     * Computes a requested idle wait, not an OS scheduling latency guarantee.
     */
    static long requestedWaitNanos(long now, long protocolDeadline, long transportDeadline) {
        long wait = NETWORK_IDLE_NANOS;
        if (protocolDeadline != Long.MAX_VALUE) {
            wait = Math.min(wait, Math.max(0, protocolDeadline - now));
        }
        if (transportDeadline != Long.MAX_VALUE) {
            wait = Math.min(wait, Math.max(0, transportDeadline - now));
        }
        return wait;
    }

    private void wake() {
        LockSupport.unpark(owner);
    }

    private void fail(Throwable cause) {
        recordFailure(cause);
        try {
            dispatcher.close();
        } catch (RuntimeException | Error closeFailure) {
            recordFailure(closeFailure);
        }
        wake();
        try {
            // This initiates the existing retirement stages; it never joins storage I/O.
            retireFailedReplicas.run();
        } catch (RuntimeException | Error retirementFailure) {
            recordFailure(retirementFailure);
        }
        System.getLogger(ProtocolShard.class.getName()).log(
                System.Logger.Level.ERROR, "Peer shard stopped after execution failure", cause);
    }

    private synchronized void recordFailure(Throwable cause) {
        if (failure == null) {
            failure = cause;
        } else if (failure != cause) {
            failure.addSuppressed(cause);
        }
        state = State.FAILED;
    }

    /**
     * Stops future cycles before waking the active owner; does not assert exit.
     */
    private void requestStop() {
        synchronized (this) {
            if (state == State.NEW) {
                state = State.STOPPING;
                initialized.complete(null);
                exited.complete(null);
            } else if (state == State.STARTING || state == State.RUNNING) {
                state = State.STOPPING;
            }
        }
        wake();
    }

    @Override
    public boolean running() {
        return state == State.RUNNING;
    }

    @Override
    public boolean terminated() {
        return exited.isDone() && release.complete()
                && dispatcher.termination().toCompletableFuture().isDone();
    }

    @Override
    public boolean onOwnerThread() {
        return owner == Thread.currentThread();
    }

    @Override
    public void close() {
        requestStop();
        if (onOwnerThread() || release.onCallerThread() || initializer == Thread.currentThread()) {
            dispatcher.close();
            return;
        }
        initialized.join();
        dispatcher.close();
        synchronized (this) {
            if (owner == null && state != State.RUNNING) {
                // Also covers an accepted executor task that has not entered yet.
                exited.complete(null);
            }
        }
        exited.join();
        dispatcher.termination().toCompletableFuture().join();
        release.close();
        state = State.CLOSED;
        Throwable stoppedBy;
        synchronized (this) {
            stoppedBy = failure;
        }
        if (stoppedBy != null) {
            throw new IllegalStateException("peer shard execution failed", stoppedBy);
        }
    }

}
