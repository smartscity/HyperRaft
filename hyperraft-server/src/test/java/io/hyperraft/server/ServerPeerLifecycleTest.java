package io.hyperraft.server;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.observability.ObservationSettings;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.storage.file.FileReplicaHostingCatalog;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.DrivenPeerTransport;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransportDuty;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(20)
class ServerPeerLifecycleTest {
    @Test
    void publicCloseCannotHoldAMonitorNeededByTheExitingPeerCallback(@TempDir Path root)
            throws Exception {
        var transport = new ControlledTransport();
        var entered = new CountDownLatch(1);
        var externalEntered = new CountDownLatch(1);
        var callbackReturned = new CountDownLatch(1);
        var clients = new ClientService() {
            @Override
            public void close() {
                externalEntered.countDown();
            }
        };
        try (var fixture = new Fixture(root, transport, clients);
             var external = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                     "server-close-test", 1, 8, ShutdownPolicy.DRAIN))) {
            transport.poll = () -> {
                entered.countDown();
                await(externalEntered);
                fixture.server.close();
                callbackReturned.countDown();
            };
            fixture.server.start();
            assertTrue(entered.await(3, TimeUnit.SECONDS));
            var closing = external.executor().submit(fixture.server::close);
            assertTrue(callbackReturned.await(3, TimeUnit.SECONDS));
            closing.get(3, TimeUnit.SECONDS);
            assertTrue(transport.closed);
            assertTrue(fixture.peers.executionTerminated());
            assertTrue(fixture.peers.storageDrained());
            assertFalse(fixture.server.running());
        } finally {
            externalEntered.countDown();
        }
    }

    @Test
    void ownerCloseUsesExistingAdministrationLaneAndDefersNativeRelease(@TempDir Path root)
            throws Exception {
        var transport = new ControlledTransport();
        var requested = new CountDownLatch(1);
        var canRequest = new CountDownLatch(1);
        var releasePoll = new CountDownLatch(1);
        try (var fixture = new Fixture(root, transport, ClientService.NONE)) {
            transport.poll = () -> {
                await(canRequest);
                fixture.server.close();
                assertFalse(transport.closed);
                assertFalse(fixture.peers.executionTerminated());
                requested.countDown();
                await(releasePoll);
            };
            fixture.server.start();
            canRequest.countDown();
            assertTrue(requested.await(3, TimeUnit.SECONDS));
            assertFalse(transport.closed);
            releasePoll.countDown();
            fixture.server.close();
            assertTrue(transport.closed);
            assertTrue(fixture.peers.executionTerminated());
            assertTrue(fixture.peers.storageDrained());
        } finally {
            canRequest.countDown();
            releasePoll.countDown();
        }
    }

    @Test
    void providerStartupCanRequestCloseWithoutJoiningItsOwnInitialization(@TempDir Path root) {
        var transport = new ControlledTransport();
        try (var fixture = new Fixture(root, transport, ClientService.NONE)) {
            transport.open = fixture.server::close;
            fixture.server.start();
            assertFalse(fixture.server.running());
            assertTrue(transport.closed);
            assertTrue(fixture.peers.executionTerminated());
        }
    }

    @Test
    void providerCloseCanReenterPublicCloseWithoutWaitingForItsOwnResult(@TempDir Path root) {
        var transport = new ControlledTransport();
        try (var fixture = new Fixture(root, transport, ClientService.NONE)) {
            transport.close = fixture.server::close;
            fixture.server.start();
            fixture.server.close();
            assertTrue(transport.closed);
            assertTrue(fixture.peers.executionTerminated());
        }
    }

    @Test
    void enteredHostingCallbackCanRequestPublicCloseWithoutWaitingForItself(@TempDir Path root) {
        var transport = new ControlledTransport();
        try (var fixture = new Fixture(root, transport, ClientService.NONE)) {
            fixture.server.start();
            fixture.lifecycle.hosting(() -> {
                fixture.server.close();
                assertFalse(fixture.server.running());
                return null;
            });
            fixture.server.close();
            assertTrue(transport.closed);
        }
    }

    @Test
    void lifecycleStopsNewHostingAndWaitsForAlreadyEnteredWorkWithoutItsMonitor() throws Exception {
        var lifetime = new ServerLifetime();
        lifetime.beginStart();
        lifetime.started();
        lifetime.finishInitialization();
        lifetime.enterHosting();
        assertTrue(lifetime.requestStop());
        assertThrows(IllegalStateException.class, lifetime::enterHosting);
        var entered = new CountDownLatch(1);
        try (var external = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hosting-close-test", 1, 8, ShutdownPolicy.DRAIN))) {
            var closing = external.executor().submit(() -> {
                assertTrue(lifetime.claimClose());
                entered.countDown();
                lifetime.awaitHosting();
                lifetime.completeClose(null);
            });
            try {
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                assertFalse(closing.isDone());
            } finally {
                lifetime.leaveHosting();
            }
            closing.get(3, TimeUnit.SECONDS);
            lifetime.awaitClose();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Uses the real public facade, lifecycle, managed resources and retirement owners.
     * The empty roster isolates lifecycle ordering; write safety has separate real-node tests.
     */
    private static final class Fixture implements AutoCloseable {
        private final HyperRaftServer server;
        private final PeerService peers;
        private final ServerLifecycle lifecycle;

        private Fixture(Path root, ControlledTransport transport, ClientService clients) {
            var cluster = new ClusterId("lifecycle");
            var node = new NodeId("node");
            var local = new Node(node, new Endpoint("127.0.0.1", 23999));
            var registry = new Registry(Map.of(cluster, Set.of(node)), Map.of(node, local),
                    Map.of(node, "aeron"));
            var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(node)));
            var settings = ObservationSettings.disabled();
            var config = new ServerConfig(cluster, local, Map.of(new GroupId("group"), membership),
                    () -> registry, new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600),
                    Duration.ofMillis(70)), new AeronTransportConfig(root.resolve("unused").toString(),
                    2001, 32, 200, false), new StorageConfig(root), settings);
            var replicas = new HostedReplicas(Map.of());
            var apply = new ApplyCoordinator(Map.of(), Map.of(), 1, 32, 16, 1);
            var snapshots = new SnapshotService(apply, Map.of(), Map.of(), Map.of());
            var observation = new ServerObservability(cluster, node, settings);
            var catalog = new FileReplicaHostingCatalog(root, node);
            var logs = new HostedLogs(1);
            peers = new PeerService(cluster, replicas, transport);
            var governance = new GovernedHostingStep(config, catalog, replicas, null);
            lifecycle = new ServerLifecycle(() -> new ServerResources(node, 1), apply,
                    snapshots, peers, clients, observation, governance, catalog, logs);
            server = new HyperRaftServer(config, replicas, apply, snapshots, clients, peers,
                    lifecycle, null, governance);
        }

        @Override
        public void close() {
            server.close();
        }
    }

    private static final class ControlledTransport implements DrivenPeerTransport {
        private Runnable open = () -> {};
        private Runnable poll = () -> {};
        private Runnable close = () -> {};
        private final AtomicBoolean entered = new AtomicBoolean();
        private volatile boolean active;
        private volatile boolean closed;

        @Override
        public PeerTransportDuty openDuty(PeerInbound inbound, Runnable ready) {
            open.run();
            return new PeerTransportDuty() {
                @Override
                public int poll(int limit) {
                    if (entered.compareAndSet(false, true)) {
                        active = true;
                        try {
                            poll.run();
                        } finally {
                            active = false;
                        }
                    }
                    return 0;
                }

                @Override
                public int drain(int limit) {
                    return 0;
                }

                @Override
                public long nextDeadlineNanos() {
                    return Long.MAX_VALUE;
                }
            };
        }

        @Override
        public void start(PeerInbound inbound, Executor executor) {
            fail("driven transport cannot start an independent loop");
        }

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {
            assertFalse(active);
            close.run();
            closed = true;
        }
    }
}
