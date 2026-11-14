package io.hyperraft.server;

import java.util.concurrent.CompletableFuture;

/**
 * Owns the single Server startup and shutdown transitions and their barriers.
 *
 * <p>State claims are short monitor operations. Resource calls and waits belong
 * to the lifecycle orchestrator and never execute while this monitor is held.
 */
final class ServerLifetime {
    private enum State {
        NEW,
        STARTING,
        RUNNING,
        STOP_REQUESTED,
        STOPPING,
        STOPPED,
        FAILED
    }

    private final CompletableFuture<Void> initialized = new CompletableFuture<>();
    private final CompletableFuture<Void> hostingDrained = new CompletableFuture<>();
    private int hostingOperations;
    private Thread hostingOwner;
    private final CompletableFuture<Void> closed = new CompletableFuture<>();
    private volatile State state = State.NEW;
    private Thread starter;
    private Thread closer;

    synchronized void beginStart() {
        if (state != State.NEW) {
            throw new IllegalStateException("server closed or already started");
        }
        state = State.STARTING;
        starter = Thread.currentThread();
    }

    synchronized void started() {
        if (state == State.STARTING) {
            state = State.RUNNING;
        }
    }

    void finishInitialization() {
        synchronized (this) {
            starter = null;
        }
        initialized.complete(null);
    }

    synchronized boolean onStartingThread() {
        return starter == Thread.currentThread();
    }

    /**
     * Returns true only for the first request, bounding deferred close work.
     */
    synchronized boolean requestStop() {
        if (state == State.NEW) {
            initialized.complete(null);
        } else if (state != State.STARTING && state != State.RUNNING) {
            return false;
        }
        state = State.STOP_REQUESTED;
        if (hostingOperations == 0) {
            hostingDrained.complete(null);
        }
        return true;
    }

    synchronized void enterHosting() {
        if (state != State.RUNNING) {
            throw new IllegalStateException("Server is not running");
        }
        if (hostingOwner != null && hostingOwner != Thread.currentThread()) {
            throw new IllegalStateException("hosting operations require the serial facade owner");
        }
        hostingOwner = Thread.currentThread();
        hostingOperations++;
    }

    synchronized void leaveHosting() {
        if (hostingOwner != Thread.currentThread() || hostingOperations == 0) {
            throw new IllegalStateException("hosting operation ownership changed");
        }
        hostingOperations--;
        if (hostingOperations == 0) {
            hostingOwner = null;
        }
        if (hostingOperations == 0 && state != State.RUNNING) {
            hostingDrained.complete(null);
        }
    }

    synchronized boolean onHostingThread() {
        return hostingOwner == Thread.currentThread();
    }

    void awaitHosting() {
        hostingDrained.join();
    }

    void awaitInitialization() {
        initialized.join();
    }

    synchronized boolean claimClose() {
        if (state != State.STOP_REQUESTED) {
            return false;
        }
        state = State.STOPPING;
        closer = Thread.currentThread();
        return true;
    }

    void completeClose(Throwable failure) {
        synchronized (this) {
            state = failure == null ? State.STOPPED : State.FAILED;
            closer = null;
        }
        if (failure == null) {
            closed.complete(null);
        } else {
            closed.completeExceptionally(failure);
        }
    }

    void awaitClose() {
        synchronized (this) {
            if (closer == Thread.currentThread()) {
                return;
            }
        }
        closed.join();
    }

    boolean running() {
        return state == State.RUNNING;
    }

    boolean stopRequested() {
        return state == State.STOP_REQUESTED;
    }
}
