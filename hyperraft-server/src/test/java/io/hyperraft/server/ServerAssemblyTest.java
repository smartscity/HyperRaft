package io.hyperraft.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.discovery.Registry;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.server.config.GovernanceSettings;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.storage.election.ElectionMetadata;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.ApplicationCodecs;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises assembly and enrollment without starting protocol or RPC workers.
 */
class ServerAssemblyTest {
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId FIRST = new GroupId("first");
    private static final GroupId SECOND = new GroupId("second");
    private final UUID authority = UUID.randomUUID();

    @TempDir
    Path root;

    @Test
    void failedRecoveryRetainsTheLogAndReleasesTheLeaseUntilSuccessfulHandoff() {
        var log = new FileLogStorage(root, NODE, SECOND);
        log.append(new LogEntry(1, 1, new byte[] {7}));
        var failure = assertThrows(RecoveryFailure.class, () -> HyperRaftServer.create(config(true)));
        assertEquals(RecoveryFailure.Reason.LOG_CORRUPTION, failure.reason());
        assertEquals(1, new FileLogStorage(root, NODE, SECOND).lastIndex());

        new FileElectionMetadataStorage(root, NODE, SECOND).save(new ElectionMetadata(1, null));
        try (var server = HyperRaftServer.create(config(false))) {
            assertFalse(server.running());
            assertEquals(Set.of(FIRST, SECOND), server.replicas().keySet());
            assertThrows(IllegalStateException.class, () -> HyperRaftServer.create(config(false)));
        }
        try (var reopened = HyperRaftServer.create(config(false))) {
            assertEquals(1, reopened.applyView(SECOND).lastLogIndex());
        }
    }

    @Test
    void rollbackClosesInReverseOrderEvenIfOneReleaseFails() {
        var order = new ArrayList<String>();
        var assembly = new IllegalArgumentException("assembly");
        var cleanup = new IllegalStateException("release");
        var failure = assertThrows(IllegalArgumentException.class, () -> {
            try (var plan = HostingPlan.open(config(true), Set.of(), false)) {
                plan.onFailure(() -> order.add("first"));
                plan.onFailure(() -> {
                    order.add("second");
                    throw cleanup;
                });
                throw assembly;
            }
        });
        assertSame(assembly, failure);
        assertEquals(List.of("second", "first"), order);
        assertSame(cleanup, failure.getSuppressed()[0]);
        try (var reopened = HostingPlan.open(config(false), Set.of(), false)) {
            assertEquals(Set.of(FIRST, SECOND), reopened.groups());
        }
    }

    @Test
    void bothTypedSourcesRejectSharedInstancesAndPermitIndependentEqualMachines() {
        var shared = new Machine();
        assertThrows(IllegalArgumentException.class,
                () -> HyperRaftServer.createTyped(config(true), Map.of(FIRST, shared, SECOND, shared)));
        assertThrows(IllegalArgumentException.class,
                () -> HyperRaftServer.createTyped(config(false), group -> shared));
        var calls = new ArrayList<GroupId>();
        try (var server = HyperRaftServer.createTyped(config(false), group -> {
            calls.add(group);
            return new Machine();
        })) {
            assertEquals(2, calls.size());
            assertEquals(server.replicas().keySet(), Set.copyOf(calls));
        }
    }

    @Test
    void fixedMapBindsOnlyActiveTypedGroupsAndNeverPermitsDynamicAttachment() throws Exception {
        var supplied = Map.<GroupId, StateMachine>of(FIRST, new Machine());
        var application = ServerApplication.fixed(Set.of(FIRST, SECOND), supplied,
                ApplicationCodecs.load(CodecFormat.RECORD), TypedWriteSettings.defaults(), ReadSettings.defaults());
        assertFalse(application.allowsDynamic());
        assertEquals(supplied, application.machines());
        application.appliers().get(SECOND).apply(new LogEntry(1, 1, new byte[] {7}));
        var removed = ServerApplication.fixed(Set.of(SECOND), supplied, application.codecs(),
                application.writes(), application.reads());
        assertTrue(removed.machines().isEmpty());
        assertFalse(removed.allowsDynamic());
    }

    @Test
    void untypedCallbacksRemainBoundIfTheCallerChangesItsMap() {
        var callbacks = new HashMap<GroupId, CommittedEntryApplier>();
        callbacks.put(FIRST, entry -> {});
        var application = ServerApplication.untyped(callbacks, TypedWriteSettings.defaults());
        callbacks.clear();
        assertEquals(Set.of(FIRST), application.appliers().keySet());
        assertThrows(UnsupportedOperationException.class, application.appliers()::clear);
    }

    @Test
    void unstartedShutdownReleasesTheTransportAndLeaseEvenAfterResourceFailure() {
        var transport = new UnstartedTransport();
        var lifecycle = beforeWorkers(config(true), transport);
        lifecycle.stop();
        lifecycle.stop();
        assertEquals(1, transport.closes);

        var failedTransport = new UnstartedTransport();
        failedTransport.closeFailure = new IllegalStateException("transport cleanup");
        var failing = beforeWorkers(config(false), failedTransport);
        var failure = assertThrows(IllegalArgumentException.class, failing::start);
        assertSame(failedTransport.closeFailure, failure.getSuppressed()[0]);
        failing.stop();
        assertEquals(1, failedTransport.closes);
        try (var reopened = HostingPlan.open(config(false), Set.of(), false)) {
            assertEquals(Set.of(FIRST, SECOND), reopened.groups());
        }
    }

    private ServerLifecycle beforeWorkers(ServerConfig config, PeerTransport transport) {
        try (var plan = HostingPlan.open(config, Set.of(), false)) {
            var hosted = new HostedReplicas(Map.of());
            var observation = new ServerObservability(config.clusterId(), NODE, config.observability());
            var apply = new ApplyCoordinator(Map.of(), Map.of(), 1, 1, 1, 1);
            var snapshots = new SnapshotService(apply, Map.of(), Map.of(), Map.of());
            var factory = new ServerReplicaFactory(new ReplicaStorageFactory(config, observation), transport,
                    apply, ServerApplication.untyped(Map.of(), TypedWriteSettings.defaults()));
            var replicas = new ServerReplicaLifecycle(plan.catalog(), hosted, snapshots,
                    ClientService.NONE, factory, true, observation);
            var governance = new GovernedHostingStep(config, plan.catalog(), hosted, replicas);
            var lifecycle = new ServerLifecycle(() -> {
                throw new IllegalArgumentException("resource factory");
            }, apply, snapshots, new PeerService(config.clusterId(), hosted, transport),
                    ClientService.NONE, observation, governance, plan.catalog());
            plan.transferOwnership();
            return lifecycle;
        }
    }

    private static final class UnstartedTransport implements PeerTransport {
        private int closes;
        private RuntimeException closeFailure;

        @Override
        public void start(PeerInbound inbound, Executor executor) {
            throw new AssertionError("unexpected transport startup");
        }

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            throw new AssertionError("unexpected protocol traffic");
        }

        @Override
        public void close() {
            closes++;
            if (closeFailure != null) {
                throw closeFailure;
            }
        }
    }

    private ServerConfig config(boolean initialize) {
        var cluster = new ClusterId("test");
        var node = new Node(NODE, new Endpoint("127.0.0.1", 23999));
        var registry = new Registry(Map.of(cluster, Set.of(NODE)), Map.of(NODE, node), Map.of(NODE, "aeron"));
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(NODE)));
        return new ServerConfig(cluster, node, Map.of(FIRST, membership, SECOND, membership), () -> registry,
                new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70)),
                new AeronTransportConfig(root.resolve("unused-driver").toString(), 2001, 32, 200, false),
                new StorageConfig(root)).withGovernance(new GovernanceSettings(authority, initialize));
    }

    /**
     * Distinct instances compare equal to expose accidental equals-based ownership.
     */
    private record Machine() implements StateMachine {
        @Override
        public <R> R apply(Command<R> command) {
            throw new AssertionError("unexpected business apply");
        }

        @Override
        public <R> R query(Query<R> query) {
            throw new AssertionError("unexpected business query");
        }
    }
}
