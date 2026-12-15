package io.hyperraft.server;

import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.diagnostic.NodeDiagnosticSnapshot;
import io.hyperraft.observability.metric.ExecutorQueueSource.Lane;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.rpc.ClientService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.net.InetSocketAddress;
import java.util.List;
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
    private final ServerObservability observability;
    private final GovernedHostingStep governance;
    private final io.hyperraft.storage.file.FileReplicaHostingCatalog catalog;
    private volatile State state = State.NEW;
    private ServerResources resources;

    synchronized void start() {
        if (state != State.NEW) {
            throw new IllegalStateException("server closed or already started");
        }
        state = State.STARTING;
        try {
            resources = resourcesFactory.get();
            observability.attachExecutorQueueSource(consumer -> {
                resources.sample(consumer);
                consumer.accept(Lane.STATE_MAILBOX, apply.pendingStateWork(),
                        apply.stateWorkCapacity(), apply.stateWorkRejections());
            });
            apply.start(resources.stateExecutor());
            snapshots.start(resources.snapshotExecutor());
            peers.start(resources.executor());
            governance.open();
            clients.start(resources.executor(), resources.administrationExecutor());
            observability.start();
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
        governance.close();
        // The provider hands off a transport during assembly, before workers
        // exist. Releasing it requires no Replica or application shutdown.
        List<Runnable> steps = resources == null
                ? List.of(peers::close, observability::close, catalog::close)
                : List.of(clients::close, snapshots::close, apply::close, peers::close,
                        resources::close, peers::finishShutdown, observability::close, catalog::close);
        RuntimeException failure = null;
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (RuntimeException cause) {
                if (failure == null) {
                    failure = cause;
                } else if (failure != cause) {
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

    InetSocketAddress metricsAddress() {
        return observability.address();
    }

    NodeDiagnosticSnapshot diagnostics() {
        return observability.diagnostics();
    }
}
