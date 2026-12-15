package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.metric.AeronCounterSource;
import io.hyperraft.observability.metric.OutboundQueueObservationTarget;
import io.hyperraft.observability.metric.TransportObservationTarget;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.codec.ApplicationCodecs;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Composes one Server from its validated application and durable local hosting plan.
 *
 * <p>All work runs on the constructing thread. No service starts here. Only
 * the completed graph passes to the lifecycle owner.
 */
final class ServerAssembler {
    private static final int MAX_HOSTED_GROUPS = 1024;

    private final ServerConfig config;
    private final HostingPlan hosting;
    private final ServerApplication application;
    private final ServerObservability observability;

    private ServerAssembler(ServerConfig config, HostingPlan hosting, ServerApplication application) {
        this.config = config;
        this.hosting = hosting;
        this.application = application;
        observability = new ServerObservability(config.clusterId(), config.node().nodeId(), config.observability());
        hosting.onFailure(observability::close);
    }

    static HyperRaftServer create(ServerConfig config) {
        requireUntypedCodec(config);
        try (HostingPlan hosting = HostingPlan.open(config, Set.of(), false)) {
            Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
            hosting.groups().forEach(group -> appliers.put(group, entry -> {}));
            var application = ServerApplication.untyped(appliers, TypedWriteSettings.defaults());
            return new ServerAssembler(config, hosting, application).assemble();
        }
    }

    /**
     * Binds the internal Apply SPI to every locally hosted Group.
     */
    static HyperRaftServer create(
            ServerConfig config, Map<GroupId, CommittedEntryApplier> appliers, int stateStripes) {
        requireUntypedCodec(config);
        try (HostingPlan hosting = HostingPlan.open(config, Set.of(), false)) {
            if (!appliers.keySet().equals(hosting.groups())) {
                throw new IllegalArgumentException("Apply Group configuration mismatch");
            }
            var defaults = TypedWriteSettings.defaults();
            var writes = new TypedWriteSettings(stateStripes, defaults.maxEntriesPerDrain(),
                    defaults.maxPendingWrites(), defaults.pendingTimeout());
            return new ServerAssembler(config, hosting, ServerApplication.untyped(appliers, writes)).assemble();
        }
    }

    static HyperRaftServer createTyped(ServerConfig config, Map<GroupId, StateMachine> machines) {
        return createTyped(config, machines, null, TypedWriteSettings.defaults());
    }

    static HyperRaftServer createTyped(ServerConfig config, Map<GroupId, StateMachine> machines,
                                       CommandCodec codec, TypedWriteSettings settings) {
        return createTyped(config, machines, codec, null, settings, ReadSettings.defaults());
    }

    static HyperRaftServer createTyped(ServerConfig config, Map<GroupId, StateMachine> machines,
                                       CommandCodec codec, QueryCodec queryCodec,
                                       TypedWriteSettings settings, ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(machines, "stateMachines");
        var codecs = ApplicationCodecs.resolve(config.codec(), codec, queryCodec);
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(readSettings, "readSettings");
        if (machines.isEmpty() || !config.groups().keySet().containsAll(machines.keySet())) {
            throw new IllegalArgumentException("typed Group configuration mismatch");
        }
        try (HostingPlan hosting = HostingPlan.open(config, machines.keySet(), false)) {
            var application = ServerApplication.fixed(hosting.groups(), machines, codecs, settings, readSettings);
            return new ServerAssembler(config, hosting, application).assemble();
        }
    }

    /**
     * Creates one fresh business StateMachine for every locally hosted typed Group.
     */
    static HyperRaftServer createTyped(ServerConfig config, StateMachineFactory factory,
                                       CommandCodec codec, QueryCodec queryCodec,
                                       TypedWriteSettings settings, ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(factory, "factory");
        var codecs = ApplicationCodecs.resolve(config.codec(), codec, queryCodec);
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(readSettings, "readSettings");
        try (HostingPlan hosting = HostingPlan.open(config, config.groups().keySet(), true)) {
            var application = ServerApplication.dynamic(hosting, factory, codecs, settings, readSettings);
            return new ServerAssembler(config, hosting, application).assemble();
        }
    }

    private static void requireUntypedCodec(ServerConfig config) {
        if (config.codec() != CodecFormat.RECORD) {
            throw new IllegalArgumentException("codec=SBE requires typed StateMachines");
        }
    }

    private HyperRaftServer assemble() {
        var storage = new ReplicaStorageFactory(config, observability);
        var logs = storage.recoverLogs(hosting.groups());
        var stores = new LinkedHashMap<GroupId, SnapshotStorage>();
        hosting.groups().forEach(group -> stores.put(group, storage.snapshots(group)));
        var transport = peerTransport();
        var apply = applyCoordinator(logs);
        var factory = new ServerReplicaFactory(storage, transport, apply, application);
        var replicas = recoverReplicas(factory, logs, stores);
        var snapshots = snapshots(apply, replicas, logs, stores);
        var clients = application.clients(config, replicas.view(), apply, observability);
        var replicaLifecycle = new ServerReplicaLifecycle(hosting.catalog(), replicas, snapshots,
                clients, factory, application.allowsDynamic(), observability);
        var peers = new PeerService(config.clusterId(), replicas, transport);
        var governance = new GovernedHostingStep(config, hosting.catalog(), replicas, replicaLifecycle);
        int stateStripes = application.writes().stateStripes();
        var serverConfig = config;
        var lifecycle = new ServerLifecycle(
                () -> new ServerResources(serverConfig.node().nodeId(), stateStripes, serverConfig.governance() != null),
                apply, snapshots, peers, clients, observability, governance, hosting.catalog());
        var server = new HyperRaftServer(config, replicas, apply, snapshots, clients, peers,
                lifecycle, replicaLifecycle, governance);
        clients.bindAdministration(new ServerAdminRouter(server)::handle);
        hosting.transferOwnership();
        return server;
    }

    private PeerTransport peerTransport() {
        var transport = PeerTransportFactory.create(config.node().endpoint(), config.transport());
        hosting.onFailure(transport::close);
        if (transport instanceof TransportObservationTarget target) {
            target.attachObservation(observability.transport());
        }
        if (transport instanceof OutboundQueueObservationTarget target) {
            target.attachOutboundQueue(observability::transportOutbound);
        }
        if (transport instanceof AeronCounterSource counters) {
            observability.attachAeronSource(counters);
        }
        return transport;
    }

    private ApplyCoordinator applyCoordinator(Map<GroupId, LogStorage> logs) {
        var observed = new LinkedHashMap<GroupId, CommittedEntryApplier>();
        application.appliers().forEach((group, applier) -> observed.put(group,
                TracedCommittedEntryApplier.observe(applier, config.node().nodeId(), group, observability)));
        var writes = application.writes();
        return new ApplyCoordinator(logs, observed, writes.stateStripes(), writes.maxEntriesPerDrain(),
                application.reads().maxPendingReadsPerGroup(), Math.max(MAX_HOSTED_GROUPS, hosting.groups().size()),
                observability.state());
    }

    private HostedReplicas recoverReplicas(ServerReplicaFactory factory, Map<GroupId, LogStorage> logs,
                                           Map<GroupId, SnapshotStorage> stores) {
        var replicas = new LinkedHashMap<GroupId, ReplicaRuntime>();
        for (GroupId group : hosting.groups()) {
            var observation = observability.replica(group, application.reads().maxPendingReadsPerGroup());
            hosting.onFailure(observation::close);
            var replica = factory.recover(group, hosting.seed(group), logs.get(group), stores.get(group),
                    application.machines().get(group), observation);
            replicas.put(group, replica);
            observability.register(group, new ReplicaDiagnosticContributor(replica));
        }
        return new HostedReplicas(replicas);
    }

    private SnapshotService snapshots(ApplyCoordinator apply, HostedReplicas replicas,
                                      Map<GroupId, LogStorage> logs, Map<GroupId, SnapshotStorage> stores) {
        var bootstraps = new LinkedHashMap<GroupId, GroupMembership>();
        var baselines = new LinkedHashMap<GroupId, BiConsumer<GroupMembership, Long>>();
        replicas.view().forEach((group, replica) -> {
            bootstraps.put(group, hosting.seed(group).bootstrap());
            baselines.put(group, replica::snapshotBaseline);
        });
        return new SnapshotService(apply, application.snapshotMachines(), stores, logs,
                bootstraps, baselines, observability.snapshots());
    }
}
