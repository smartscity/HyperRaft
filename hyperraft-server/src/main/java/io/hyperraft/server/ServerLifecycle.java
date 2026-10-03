package io.hyperraft.server;

import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.rpc.ClientService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.util.function.Supplier;

/**
 * Server-owned resource lifecycle, including partial-start rollback and ordered
 * shutdown.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ServerLifecycle {
    private enum State {
        NEW,
        STARTING,
        RUNNING,
        STOPPING,
        STOPPED,
        FAILED
    }

    private final Supplier<ServerResources> resourcesFactory;
    private final ApplyCoordinator apply;
    private final SnapshotService snapshots;
    private final PeerService peers;
    private final ClientService clients;
    private volatile State state = State.NEW;
    private ServerResources resources;

    synchronized void start() {
        if (state != State.NEW) {
            throw new IllegalStateException("server closed or already started");
        }
        state = State.STARTING;
        try {
            resources = resourcesFactory.get();
            apply.start(resources.stateExecutor());
            snapshots.start(resources.snapshotExecutor());
            peers.start(resources.executor());
            clients.start(resources.executor(), resources.administrationExecutor());
            state = State.RUNNING;
        } catch (RuntimeException failure) {
            try {
                shutdown();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            state = State.FAILED;
            throw failure;
        }
    }

    synchronized void stop() {
        if (state == State.STOPPED || state == State.FAILED) {
            return;
        }
        state = State.STOPPING;
        try {
            shutdown();
        } finally {
            state = State.STOPPED;
        }
    }

    private void shutdown() {
        if (resources == null) {
            return;
        }
        RuntimeException failure = null;
        for (Runnable step :
                java.util.List.<Runnable>of(
                        clients::close,
                        snapshots::close,
                        apply::close,
                        peers::close,
                        resources::close,
                        peers::finishShutdown)) {
            try {
                step.run();
            } catch (RuntimeException cause) {
                if (failure == null) {
                    failure = cause;
                } else {
                    failure.addSuppressed(cause);
                }
            }
        }
        resources = null;
        if (failure != null) {
            throw failure;
        }
    }

    boolean running() {
        return state == State.RUNNING && peers.running();
    }
}
