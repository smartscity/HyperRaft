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

import java.util.function.Supplier;
import java.net.InetSocketAddress;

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
    private final HostedLogs logs;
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
            state = State.STOPPED;
        } catch (RuntimeException | Error failure) {
            state = State.FAILED;
            throw failure;
        }
    }

    private void shutdown() {
        governance.close();
        RuntimeException failure = null;
        for (Runnable step :
                java.util.List.<Runnable>of(
                        clients::close,
                        snapshots::close,
                        apply::close,
                        peers::close,
                        peers::finishShutdown,
                        () -> {
                            requireStorageDrained();
                            if (resources != null) {
                                resources.close();
                            }
                        },
                        () -> {
                            requireStorageDrained();
                            logs.close();
                        },
                        observability::close,
                        () -> {
                            requireStorageDrained();
                            catalog.close();
                        })) {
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
        if (peers.storageDrained()) {
            resources = null;
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Retains log handles and the hosting lease if accepted I/O may still run.
     */
    private void requireStorageDrained() {
        if (!peers.storageDrained()) {
            throw new IllegalStateException("Replica storage retirement is not established");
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
