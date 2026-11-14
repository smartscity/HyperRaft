package io.hyperraft.server;

import io.hyperraft.runtime.replica.ReplicaDispatcher;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Preserves independently driven providers while awaiting the managed dispatcher.
 *
 * <p>The provider retains its existing start/close contract. No new task or pool
 * is introduced. Startup and exit barriers are awaited outside state monitors.
 */
final class IndependentPeerExecution implements PeerExecution {
    private enum State {
        NEW,
        STARTING,
        RUNNING,
        STOPPING,
        FAILED,
        CLOSED
    }

    private final PeerTransport transport;
    private final ReplicaDispatcher dispatcher;
    private final Runnable retireFailedReplicas;
    private final PeerTransportRelease release;
    private final CompletableFuture<Void> initialized = new CompletableFuture<>();
    private volatile State state = State.NEW;
    private volatile Thread initializer;
    private volatile Throwable failure;

    IndependentPeerExecution(PeerTransport transport, ReplicaDispatcher dispatcher,
                             Runnable retireFailedReplicas) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.retireFailedReplicas = Objects.requireNonNull(retireFailedReplicas, "retireFailedReplicas");
        release = new PeerTransportRelease(transport);
    }

    @Override
    public void start(PeerInbound inbound, ExecutorService resources) {
        synchronized (this) {
            if (state != State.NEW) {
                throw new IllegalStateException("peer execution already started or stopped");
            }
            state = State.STARTING;
            initializer = Thread.currentThread();
        }
        try {
            transport.start(inbound, resources);
            boolean startDispatcher;
            synchronized (this) {
                startDispatcher = state == State.STARTING;
                if (startDispatcher) {
                    state = State.RUNNING;
                }
            }
            if (startDispatcher) {
                dispatcher.start(resources);
                // Capture this execution generation; no replacement is opened by this strategy.
                dispatcher.termination().whenComplete((ignored, failure) -> dispatcherExited());
            }
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                state = State.FAILED;
                this.failure = failure;
            }
            try {
                dispatcher.close();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        } finally {
            initializer = null;
            initialized.complete(null);
        }
    }

    private void dispatcherExited() {
        synchronized (this) {
            if (state != State.RUNNING) {
                return;
            }
            state = State.FAILED;
            failure = new IllegalStateException("independent Replica dispatcher exited unexpectedly");
        }
        try {
            retireFailedReplicas.run();
        } catch (RuntimeException | Error cleanup) {
            failure.addSuppressed(cleanup);
        }
        System.getLogger(IndependentPeerExecution.class.getName()).log(
                System.Logger.Level.ERROR, "Independent peer execution stopped", failure);
    }

    @Override
    public boolean running() {
        return state == State.RUNNING;
    }

    @Override
    public boolean terminated() {
        return release.complete() && dispatcher.termination().toCompletableFuture().isDone();
    }

    @Override
    public boolean onOwnerThread() {
        return dispatcher.onOwnerThread();
    }

    @Override
    public void close() {
        synchronized (this) {
            if (state == State.NEW) {
                initialized.complete(null);
            }
            if (state != State.CLOSED && state != State.FAILED) {
                state = State.STOPPING;
            }
        }
        dispatcher.close();
        if (onOwnerThread() || release.onCallerThread() || initializer == Thread.currentThread()) {
            return;
        }
        initialized.join();
        // Startup may have opened a generation after the first stop request.
        dispatcher.close();
        dispatcher.termination().toCompletableFuture().join();
        release.close();
        state = State.CLOSED;
        if (failure != null) {
            throw new IllegalStateException("independent peer execution failed", failure);
        }
    }
}
