package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.observability.metric.AeronCounterSource;
import io.hyperraft.observability.metric.TransportObservationTarget;
import io.hyperraft.observability.metric.OutboundQueueObservationTarget;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.runtime.recovery.RecoveryFailure.Reason;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.server.rpc.ClientServiceFactory;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.log.LogCorruptionFailure;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.file.FileReplicaHostingCatalog;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.ApplicationCodecs;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Builds the Server object graph; retains no lifecycle, request, or consensus
 * state.
 */
final class ServerAssembler {
    private static final int MAX_HOSTED_GROUPS = 1024;

    private ServerAssembler() {}

    static HyperRaftServer create(ServerConfig config) {
        requireUntypedCodec(config);
        try (HostingPlan hosting = hosting(config, Set.of())) {
            Map<GroupId, CommittedEntryApplier> noOp = new LinkedHashMap<>();
            for (GroupId groupId : hosting.groups().keySet()) {
                noOp.put(groupId, entry -> {});
            }
            return assemble(
                    config,
                    hosting,
                    noOp,
                    TypedWriteSettings.defaults(),
                    Set.of(),
                    Map.of(),
                    new DefaultQueryCodec(),
                    ReadSettings.defaults(),
                    null,
                    null,
                    true);
        }
    }

    /**
     * MVP-only internal Apply SPI; this does not define the business
     * StateMachine API.
     */
    static HyperRaftServer create(
            ServerConfig config, Map<GroupId, CommittedEntryApplier> appliers, int stateStripes) {
        requireUntypedCodec(config);
        try (HostingPlan hosting = hosting(config, Set.of())) {
            if (!appliers.keySet().equals(hosting.groups().keySet())) {
                throw new IllegalArgumentException("Apply Group configuration mismatch");
            }
            TypedWriteSettings defaults = TypedWriteSettings.defaults();
            return assemble(
                    config,
                    hosting,
                    appliers,
                    new TypedWriteSettings(
                            stateStripes,
                            defaults.maxEntriesPerDrain(),
                            defaults.maxPendingWrites(),
                            defaults.pendingTimeout()),
                    Set.of(),
                    Map.of(),
                    new DefaultQueryCodec(),
                    ReadSettings.defaults(),
                    null,
                    null,
                    true);
        }
    }

    static HyperRaftServer createTyped(
            ServerConfig config, Map<GroupId, StateMachine> stateMachines) {
        return createTyped(
                config, stateMachines, null, TypedWriteSettings.defaults());
    }

    static HyperRaftServer createTyped(
            ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec,
            TypedWriteSettings settings) {
        return createTyped(
                config,
                stateMachines,
                codec,
                null,
                settings,
                ReadSettings.defaults());
    }

    static HyperRaftServer createTyped(
            ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec,
            QueryCodec queryCodec,
            TypedWriteSettings settings,
            ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(stateMachines, "stateMachines");
        var codecs = ApplicationCodecs.resolve(config.codec(), codec, queryCodec);
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(readSettings, "readSettings");
        if (stateMachines.isEmpty()
                || !config.groups().keySet().containsAll(stateMachines.keySet())) {
            throw new IllegalArgumentException("typed Group configuration mismatch");
        }
        try (HostingPlan hosting = hosting(config, stateMachines.keySet())) {
            IdentityHashMap<StateMachine, Boolean> identities = new IdentityHashMap<>();
            for (StateMachine machine : stateMachines.values()) {
                if (identities.put(Objects.requireNonNull(machine, "StateMachine"), true) != null) {
                    throw new IllegalArgumentException("StateMachine instance shared by Groups");
                }
            }
            Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
            for (GroupId groupId : hosting.groups().keySet()) {
                StateMachine machine = stateMachines.get(groupId);
                appliers.put(
                        groupId,
                        machine == null ? entry -> {} : new TypedStateMachineApplier(machine, codecs.commands()));
            }
            return assemble(
                    config,
                    hosting,
                    appliers,
                    settings,
                    stateMachines.keySet().stream()
                            .filter(hosting.groups()::containsKey)
                            .collect(java.util.stream.Collectors.toUnmodifiableSet()),
                    stateMachines,
                    codecs.queries(),
                    readSettings,
                    null,
                    null,
                    false);
        }
    }

    /**
     * Creates one fresh business StateMachine for every locally hosted typed Group.
     */
    static HyperRaftServer createTyped(
            ServerConfig config,
            StateMachineFactory factory,
            CommandCodec codec,
            QueryCodec queryCodec,
            TypedWriteSettings settings,
            ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(factory, "factory");
        var codecs = ApplicationCodecs.resolve(config.codec(), codec, queryCodec);
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(readSettings, "readSettings");
        try (HostingPlan hosting = hosting(config, config.groups().keySet(), true)) {
            Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
            IdentityHashMap<StateMachine, Boolean> identities = new IdentityHashMap<>();
            for (GroupId group : hosting.groups().keySet()) {
                if (hosting.catalog().typed(group)) {
                    StateMachine machine = Objects.requireNonNull(factory.create(group), "StateMachine");
                    if (identities.put(machine, true) != null) {
                        throw new IllegalArgumentException("StateMachine instance shared by Groups");
                    }
                    machines.put(group, machine);
                }
            }
            Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
            hosting.groups().keySet().forEach(group -> {
                StateMachine machine = machines.get(group);
                appliers.put(group, machine == null ? entry -> {}
                        : new TypedStateMachineApplier(machine, codecs.commands()));
            });
            return assemble(config, hosting, appliers, settings, machines.keySet(),
                    machines, codecs.queries(), readSettings, factory, codecs.commands(), true);
        }
    }

    private static void requireUntypedCodec(ServerConfig config) {
        if (config.codec() != CodecFormat.RECORD) {
            throw new IllegalArgumentException("codec=SBE requires typed StateMachines");
        }
    }

    private static HyperRaftServer assemble(
            ServerConfig config,
            HostingPlan hosting,
            Map<GroupId, CommittedEntryApplier> appliers,
            TypedWriteSettings settings,
            Set<GroupId> typedGroups,
            Map<GroupId, StateMachine> stateMachines,
            QueryCodec queryCodec,
            ReadSettings readSettings,
            StateMachineFactory dynamicMachines,
            CommandCodec dynamicCodec,
            boolean allowDynamic) {
        Objects.requireNonNull(config, "config");
        try (ServerAssemblyScope assembly = new ServerAssemblyScope()) {
            ServerObservability observability = new ServerObservability(
                    config.clusterId(), config.node().nodeId(), config.observability());
            assembly.onFailure(observability::close);
            HostedLogs ownedLogs = new HostedLogs(Math.max(MAX_HOSTED_GROUPS, hosting.groups().size()));
            assembly.onFailure(ownedLogs::close);
            Map<GroupId, LogStorage> logs = createLogs(config, hosting.groups().keySet(),
                    observability, ownedLogs);
            Map<GroupId, SnapshotStorage> stores =
                    createSnapshotStores(config, hosting.groups().keySet());
            Map<GroupId, StateMachine> activeMachines = new LinkedHashMap<>();
            stateMachines.forEach((group, machine) -> {
                if (hosting.groups().containsKey(group)) {
                    activeMachines.put(group, machine);
                }
            });
            Map<GroupId, SnapshotStateMachine> capable = new LinkedHashMap<>();
            activeMachines.forEach((group, machine) -> {
                if (machine instanceof SnapshotStateMachine snapshotMachine) {
                    capable.put(group, snapshotMachine);
                }
            });
            PeerTransport transport =
                    PeerTransportFactory.create(config.node().endpoint(), config.transport());
            assembly.onFailure(transport::close);
            if (transport instanceof TransportObservationTarget target) {
                target.attachObservation(observability.transport());
            }
            if (transport instanceof OutboundQueueObservationTarget target) {
                target.attachOutboundQueue(observability::transportOutbound);
            }
            if (transport instanceof AeronCounterSource counters) {
                observability.attachAeronSource(counters);
            }
            Map<GroupId, CommittedEntryApplier> observedAppliers = new LinkedHashMap<>();
            appliers.forEach((group, applier) -> {
                CommittedEntryApplier traced = new TracedCommittedEntryApplier(applier,
                        config.node().nodeId().value(), group.value());
                observedAppliers.put(group, observability.enabled()
                        ? new ObservedCommittedEntryApplier(traced, observability.state()) : traced);
            });
            ApplyCoordinator apply =
                    new ApplyCoordinator(
                            logs,
                            observedAppliers,
                            settings.stateStripes(),
                            settings.maxEntriesPerDrain(),
                            readSettings.maxPendingReadsPerGroup(),
                            Math.max(MAX_HOSTED_GROUPS, hosting.groups().size()),
                            observability.state());
            assembly.onFailure(apply::close);
            Map<GroupId, GroupMembership> bootstraps = new LinkedHashMap<>();
            hosting.groups().forEach((group, membership) -> bootstraps.put(group,
                    membership));
            HostedReplicas replicas = assembleReplicas(
                    config, hosting.groups(), hosting.catalog(), logs, stores, capable, transport, apply, readSettings,
                    observability, assembly);
            replicas.view().values().forEach(replica -> replica.configureAppends(settings.appends()));
            replicas.view().forEach((group, replica) -> observability.register(
                    group, new ReplicaDiagnosticContributor(replica)));
            Map<GroupId, java.util.function.BiConsumer<GroupMembership, Long>> baselines =
                    new LinkedHashMap<>();
            replicas.view().forEach((group, replica) -> baselines.put(group,
                    replica::snapshotBaseline));
            SnapshotService snapshots = new SnapshotService(apply, capable, stores, logs,
                    bootstraps, baselines, observability.snapshots());
            assembly.onFailure(snapshots::close);
            ClientService clients =
                    ClientServiceFactory.create(
                            config,
                            typedGroups,
                            replicas.view(),
                            activeMachines,
                            apply,
                            settings,
                            queryCodec,
                            readSettings,
                            dynamicMachines != null,
                            observability,
                            Math.max(MAX_HOSTED_GROUPS, hosting.groups().size()));
            assembly.onFailure(clients::close);
            ServerReplicaLifecycle replicaLifecycle = new ServerReplicaLifecycle(
                    hosting.catalog(), replicas, snapshots,
                    clients, new ServerReplicaFactory(config, transport, apply, readSettings,
                            dynamicMachines, dynamicCodec, activeMachines, observability,
                            settings.appends(), ownedLogs),
                    allowDynamic, observability);
            PeerService peers = new PeerService(config.clusterId(), replicas, transport);
            var governance = new GovernedHostingStep(config, hosting.catalog(), replicas, replicaLifecycle);
            ServerLifecycle lifecycle =
                    new ServerLifecycle(
                            () -> new ServerResources(config.node().nodeId(), settings.stateStripes(),
                                    config.governance() != null),
                            apply,
                            snapshots,
                            peers,
                            clients,
                            observability,
                            governance,
                            hosting.catalog(),
                            ownedLogs);
            HyperRaftServer server = new HyperRaftServer(config, replicas, apply, snapshots,
                    clients, peers, lifecycle, replicaLifecycle, governance);
            clients.bindAdministration(new ServerAdminRouter(server)::handle);
            assembly.transferOwnership();
            hosting.transferOwnership();
            return server;
        }
    }

    private static Map<GroupId, SnapshotStorage> createSnapshotStores(
            ServerConfig config, Set<GroupId> groups) {
        Map<GroupId, SnapshotStorage> stores = new LinkedHashMap<>();
        for (GroupId group : groups) {
            stores.put(group, new FileSnapshotStorage(
                    config.storage().directory(), config.node().nodeId(), group));
        }
        return stores;
    }

    private static Map<GroupId, LogStorage> createLogs(
            ServerConfig config, Set<GroupId> groups,
            ServerObservability observability, HostedLogs logs) {
        LogIoObserver ioObserver = observability.enabled()
                ? new ObservedLogIo(observability.storageIo()) : LogIoObserver.DISABLED;
        for (GroupId group : groups) {
            try {
                FileLogStorage log = new FileLogStorage(
                        config.storage().directory(), config.node().nodeId(), group,
                        new io.hyperraft.storage.log.FileLogStorageOptions(config.storage().segmentBytes(),
                                TracedLogIo.wrap(ioObserver, config.node().nodeId().value(), group.value()),
                                logs.writeBuffers()));
                try (ServerAssemblyScope assembly = new ServerAssemblyScope()) {
                    assembly.onFailure(log::close);
                    logs.retain(group, observability.enabled()
                            ? new ObservedLogStorage(log, observability.registry(),
                                    observability.storageSegments().group(group)) : log);
                    assembly.transferOwnership();
                }
            } catch (StorageIoFailure failure) {
                throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, 0, failure);
            } catch (LogCorruptionFailure failure) {
                observability.storageIo().corrupted();
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
            } catch (RuntimeException failure) {
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
            }
        }
        return logs.view();
    }

    private static HostedReplicas assembleReplicas(
            ServerConfig config,
            Map<GroupId, GroupMembership> groups,
            FileReplicaHostingCatalog catalog,
            Map<GroupId, LogStorage> logs,
            Map<GroupId, SnapshotStorage> stores,
            Map<GroupId, SnapshotStateMachine> machines,
            PeerTransport transport,
            ApplyCoordinator apply,
            ReadSettings reads,
            ServerObservability observability,
            ServerAssemblyScope assembly) {
        Map<GroupId, ReplicaRuntime> replicas = new LinkedHashMap<>();
        for (var group : groups.entrySet()) {
            Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
            for (NodeId id : config.discovery().registry().clusterNodes()
                    .getOrDefault(config.clusterId(), java.util.Set.of())) {
                peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
            }
            GroupId id = group.getKey();
            ReplicaObservation observation = observability.replica(
                    id, reads.maxPendingReadsPerGroup());
            try {
                ReplicaRuntime replica = new ReplicaRuntime(
                            config.clusterId(),
                            id,
                            config.node().nodeId(),
                            group.getValue(),
                            peers,
                            config.election(),
                            new FileElectionMetadataStorage(
                                    config.storage().directory(), config.node().nodeId(), id),
                            logs.get(id),
                            transport,
                            apply,
                            reads,
                            stores.get(id),
                            machines.get(id),
                            observation, config.governance() == null ? null : config.governance().authorityId(),
                            catalog.hosted().get(id).admissionAfterConfigurationIndex())
                                .configureReplication(config.replication());
                assembly.onFailure(replica::close);
                replicas.put(id, replica);
            } catch (RuntimeException failure) {
                observation.close();
                throw failure;
            }
        }
        return new HostedReplicas(replicas);
    }

    private static HostingPlan hosting(ServerConfig config, Set<GroupId> typed) {
        return hosting(config, typed, false);
    }

    private static HostingPlan hosting(ServerConfig config, Set<GroupId> typed,
                                       boolean supportsDynamicTyped) {
        FileReplicaHostingCatalog catalog = config.governance() == null
                ? new FileReplicaHostingCatalog(config.storage().directory(), config.node().nodeId())
                : new FileReplicaHostingCatalog(config.storage().directory(), config.clusterId(),
                        config.node().nodeId(), config.governance().authorityId(), config.governance().initialize());
        try {
            Map<GroupId, FileReplicaHostingCatalog.HostingSeed> seeds =
                    catalog.initialize(config.groups(), typed);
            Map<GroupId, GroupMembership> groups = new LinkedHashMap<>();
            seeds.forEach((group, seed) -> {
                if (catalog.typed(group) != typed.contains(group)
                        && (!supportsDynamicTyped || config.groups().containsKey(group))) {
                    throw new IllegalArgumentException("typed Group hosting mismatch");
                }
                groups.put(group, seed.bootstrap());
            });
            return new HostingPlan(catalog, Map.copyOf(groups));
        } catch (RuntimeException | Error failure) {
            try {
                catalog.close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * Holds the enrollment lease until assembly transfers it to ServerLifecycle.
     */
    @lombok.RequiredArgsConstructor
    private static final class HostingPlan implements AutoCloseable {
        private enum Ownership { ASSEMBLY, SERVER }
        @lombok.Getter(lombok.AccessLevel.PACKAGE)
        @lombok.experimental.Accessors(fluent = true)
        private final FileReplicaHostingCatalog catalog;
        @lombok.Getter(lombok.AccessLevel.PACKAGE)
        @lombok.experimental.Accessors(fluent = true)
        private final Map<GroupId, GroupMembership> groups;
        private Ownership ownership = Ownership.ASSEMBLY;

        void transferOwnership() {
            ownership = Ownership.SERVER;
        }

        @Override
        public void close() {
            if (ownership == Ownership.ASSEMBLY) {
                catalog.close();
            }
        }
    }
}
