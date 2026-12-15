package io.hyperraft.server;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.observability.ObservationSettings;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.file.FileReplicaHostingCatalog.HostingSeed;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ServerReplicaFactoryTest {
    @Test
    void failedRecoveryReleasesObservationsAndAllowsRetryWithoutLosingTheLog(@TempDir Path root) {
        try (PreparationFixture fixture = new PreparationFixture(root, 8)) {
            GroupId group = new GroupId("recovering");
            FileLogStorage log = fixture.log(group);
            log.append(new LogEntry(1, 1, new byte[] {1}));
            RecoveryFailure failure = assertThrows(RecoveryFailure.class,
                    () -> fixture.factory.prepare(group, fixture.membership));
            assertEquals(RecoveryFailure.Reason.LOG_CORRUPTION, failure.reason());
            assertThrows(IllegalArgumentException.class, () -> fixture.apply.view(group));
            fixture.assertNoObservations(group);
            assertEquals(1, fixture.log(group).lastIndex(), "rollback must retain durable data");

            fixture.saveTerm(group);
            var prepared = fixture.factory.prepare(group, fixture.membership);
            try {
                assertEquals(1, prepared.log().lastIndex());
                assertNotNull(fixture.apply.view(group));
                assertEquals(1, fixture.sample("hyperraft_storage_segments"));
                assertTrue(fixture.observation.registry().scrape().contains("group_id=\"recovering\""));
            } finally {
                fixture.withdraw(group, prepared);
            }
            fixture.assertNoObservations(group);
        }
    }

    @Test
    void exhaustedStateCapacityDoesNotPublishUnhostedStorage(@TempDir Path root) {
        try (PreparationFixture fixture = new PreparationFixture(root, 1)) {
            GroupId active = new GroupId("active");
            fixture.log(active).append(new LogEntry(1, 1, new byte[] {1}));
            fixture.saveTerm(active);
            var prepared = fixture.factory.prepare(active, fixture.membership);
            try {
                double activeBytes = fixture.sample("hyperraft_storage_active_segment_bytes");
                GroupId rejected = new GroupId("rejected");
                fixture.log(rejected).append(new LogEntry(1, 1, new byte[] {2}));
                fixture.saveTerm(rejected);
                assertThrows(IllegalStateException.class,
                        () -> fixture.factory.prepare(rejected, fixture.membership));
                assertThrows(IllegalArgumentException.class, () -> fixture.apply.view(rejected));
                assertNotNull(fixture.apply.view(active));
                assertEquals(1, fixture.sample("hyperraft_storage_segments"));
                assertEquals(activeBytes, fixture.sample("hyperraft_storage_active_segment_bytes"));
                assertFalse(fixture.observation.registry().scrape().contains("group_id=\"rejected\""));
            } finally {
                fixture.withdraw(active, prepared);
            }
            fixture.assertNoObservations(active);
        }
    }

    @Test
    void duplicatePreparationCannotWithdrawTheExistingReplicaObservations(@TempDir Path root) {
        try (PreparationFixture fixture = new PreparationFixture(root, 8)) {
            GroupId group = new GroupId("active");
            fixture.log(group).append(new LogEntry(1, 1, new byte[] {1}));
            fixture.saveTerm(group);
            var prepared = fixture.factory.prepare(group, fixture.membership);
            try {
                String before = fixture.observation.registry().scrape();
                assertThrows(IllegalStateException.class,
                        () -> fixture.factory.prepare(group, fixture.membership));
                assertNotNull(fixture.apply.view(group));
                assertEquals(1, fixture.sample("hyperraft_storage_segments"));
                assertTrue(fixture.observation.registry().scrape().contains("group_id=\"active\""));
                assertEquals(queueCapacity(before), queueCapacity(fixture.observation.registry().scrape()));
            } finally {
                fixture.withdraw(group, prepared);
            }
            fixture.assertNoObservations(group);
        }
    }

    private static double queueCapacity(String scrape) {
        return scrape.lines().filter(line -> line.startsWith("hyperraft_runtime_queue_capacity{"))
                .mapToDouble(PreparationFixture::value).sum();
    }

    /**
     * Owns one real State stripe and durable storage without opening transport or export.
     */
    private static final class PreparationFixture implements AutoCloseable {
        private final Path root;
        private final NodeId node = new NodeId("node");
        private final HostingSeed membership = new HostingSeed(GroupMembershipConfig.voters(Set.of(node)), 0);
        private final ManagedExecutor worker;
        private final ApplyCoordinator apply;
        private final ServerObservability observation;
        private final ServerReplicaFactory factory;

        private PreparationFixture(Path root, int capacity) {
            this.root = root;
            ClusterId cluster = new ClusterId("test");
            Node local = new Node(node, new Endpoint("127.0.0.1", 23999));
            Registry registry = new Registry(Map.of(cluster, Set.of(node)), Map.of(node, local),
                    Map.of(node, "aeron"));
            ObservationSettings settings = new ObservationSettings(
                    true, new InetSocketAddress("127.0.0.1", 0), false);
            ServerConfig config = new ServerConfig(cluster, local,
                    Map.of(new GroupId("bootstrap"), membership.bootstrap()), () -> registry,
                    new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600),
                            Duration.ofMillis(70)),
                    new AeronTransportConfig(root.resolve("unused-driver").toString(),
                            2001, 32, 200, false), new StorageConfig(root), settings);
            worker = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                    "replica-preparation-test", 1, 8, ShutdownPolicy.DRAIN));
            apply = new ApplyCoordinator(Map.of(), Map.of(), 1, 32, 16, capacity);
            observation = new ServerObservability(cluster, node, settings);
            apply.start(worker.executor());
            factory = new ServerReplicaFactory(new ReplicaStorageFactory(config, observation),
                    new UnusedTransport(), apply,
                    ServerApplication.untyped(Map.of(), TypedWriteSettings.defaults()));
        }

        FileLogStorage log(GroupId group) {
            return new FileLogStorage(root, node, group);
        }

        void saveTerm(GroupId group) {
            new FileElectionMetadataStorage(root, node, group).save(new ElectionMetadata(1, null));
        }

        void withdraw(GroupId group, ServerReplicaFactory.PreparedReplica prepared) {
            prepared.replica().close();
            observation.unregister(group);
            factory.unregister(group);
        }

        void assertNoObservations(GroupId group) {
            assertEquals(0, sample("hyperraft_storage_segments"));
            assertEquals(0, sample("hyperraft_storage_active_segment_bytes"));
            String scrape = observation.registry().scrape();
            assertFalse(scrape.contains("group_id=\"" + group.value() + "\""));
            assertEquals(0, queueCapacity(scrape));
        }

        double sample(String metric) {
            return observation.registry().scrape().lines()
                    .filter(line -> line.startsWith(metric + "{"))
                    .mapToDouble(PreparationFixture::value).findFirst().orElseThrow();
        }

        private static double value(String line) {
            return Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1));
        }

        @Override
        public void close() {
            apply.close();
            worker.close();
            observation.close();
        }
    }

    private static final class UnusedTransport implements PeerTransport {
        @Override
        public void start(PeerInbound inbound, Executor executor) {
            throw new AssertionError("preparation must not start transport");
        }

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, PeerMessage message) {
            throw new AssertionError("preparation must not send messages");
        }

        @Override
        public void close() {
        }
    }
}
