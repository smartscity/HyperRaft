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
    private final Supplier<ServerResources> resourcesFactory;
    private final ApplyCoordinator apply;
    private final SnapshotService snapshots;
    private final PeerService peers;
    private final ClientService clients;
    private final ServerObservability observability;
    private final GovernedHostingStep governance;
    private final io.hyperraft.storage.file.FileReplicaHostingCatalog catalog;
    private final HostedLogs logs;
    private final ServerLifetime lifetime = new ServerLifetime();
    private volatile ServerResources resources;

    void start() {
        lifetime.beginStart();
        Throwable startupFailure = null;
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
            lifetime.started();
        } catch (RuntimeException | Error failure) {
            startupFailure = failure;
            lifetime.requestStop();
        } finally {
            lifetime.finishInitialization();
        }
        if (startupFailure != null) {
            try {
                finishStop(true);
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != startupFailure) {
                    startupFailure.addSuppressed(cleanup);
                }
            }
            if (startupFailure instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) startupFailure;
        }
        if (lifetime.stopRequested()) {
            finishStop(true);
        }
    }

    void stop() {
        boolean firstRequest = lifetime.requestStop();
        if (lifetime.onStartingThread()) {
            // The startup caller will finalize after its initialization barrier.
            return;
        }
        if (peers.onOwnerThread()) {
            if (firstRequest) {
                peers.requestOwnerStop();
                // Reuse the existing bounded lifecycle lane; never join the peer owner.
                resources.administrationExecutor().execute(() -> finishStop(false));
            }
            return;
        }
        if (lifetime.onHostingThread()) {
            if (firstRequest) {
                resources.administrationExecutor().execute(() -> finishStop(false));
            }
            return;
        }
        finishStop(true);
    }

    private void finishStop(boolean awaitAnotherCloser) {
        lifetime.awaitInitialization();
        if (!lifetime.claimClose()) {
            // An administration task must not wait for an external closer that
            // may itself be draining the administration executor.
            if (awaitAnotherCloser) {
                lifetime.awaitClose();
            }
            return;
        }
        Throwable failure = null;
        try {
            lifetime.awaitHosting();
            shutdown();
        } catch (RuntimeException | Error cause) {
            failure = cause;
            throw cause;
        } finally {
            lifetime.completeClose(failure);
        }
    }

    <T> T hosting(Supplier<T> operation) {
        lifetime.enterHosting();
        try {
            if (!peers.running()) {
                throw new IllegalStateException("Server is not running");
            }
            return operation.get();
        } finally {
            lifetime.leaveHosting();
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
                            requirePeerRetirement();
                            if (resources != null) {
                                resources.close();
                            }
                        },
                        () -> {
                            requirePeerRetirement();
                            logs.close();
                        },
                        observability::close,
                        () -> {
                            requirePeerRetirement();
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
        if (peers.storageDrained() && peers.executionTerminated()) {
            resources = null;
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Retains log handles and the hosting lease if accepted I/O may still run.
     */
    private void requirePeerRetirement() {
        if (!peers.executionTerminated()) {
            throw new IllegalStateException("Peer execution exit and transport close are not established");
        }
        if (!peers.storageDrained()) {
            throw new IllegalStateException("Replica storage retirement is not established");
        }
    }

    boolean running() {
        return lifetime.running() && peers.running();
    }

    InetSocketAddress metricsAddress() {
        return observability.address();
    }

    NodeDiagnosticSnapshot diagnostics() {
        return observability.diagnostics();
    }
}
