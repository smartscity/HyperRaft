package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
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
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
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
    private ServerAssembler() {}

    static HyperRaftServer create(ServerConfig config) {
        Map<GroupId, CommittedEntryApplier> noOp = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            noOp.put(groupId, entry -> {});
        }
        return assemble(
                config,
                noOp,
                TypedWriteSettings.defaults(),
                Set.of(),
                Map.of(),
                new DefaultQueryCodec(),
                ReadSettings.defaults());
    }

    /**
     * MVP-only internal Apply SPI; this does not define the business
     * StateMachine API.
     */
    static HyperRaftServer create(
            ServerConfig config, Map<GroupId, CommittedEntryApplier> appliers, int stateStripes) {
        TypedWriteSettings defaults = TypedWriteSettings.defaults();
        return assemble(
                config,
                appliers,
                new TypedWriteSettings(
                        stateStripes,
                        defaults.maxEntriesPerDrain(),
                        defaults.maxPendingWrites(),
                        defaults.pendingTimeout()),
                Set.of(),
                Map.of(),
                new DefaultQueryCodec(),
                ReadSettings.defaults());
    }

    static HyperRaftServer createTyped(
            ServerConfig config, Map<GroupId, StateMachine> stateMachines) {
        return createTyped(
                config, stateMachines, new DefaultCommandCodec(), TypedWriteSettings.defaults());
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
                new DefaultQueryCodec(),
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
        Objects.requireNonNull(codec, "codec");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(queryCodec, "queryCodec");
        Objects.requireNonNull(readSettings, "readSettings");
        if (stateMachines.isEmpty()
                || !config.groups().keySet().containsAll(stateMachines.keySet())) {
            throw new IllegalArgumentException("typed Group configuration mismatch");
        }
        IdentityHashMap<StateMachine, Boolean> identities = new IdentityHashMap<>();
        for (StateMachine machine : stateMachines.values()) {
            if (identities.put(Objects.requireNonNull(machine, "StateMachine"), true) != null) {
                throw new IllegalArgumentException("StateMachine instance shared by Groups");
            }
        }
        Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            StateMachine machine = stateMachines.get(groupId);
            appliers.put(
                    groupId,
                    machine == null ? entry -> {} : new TypedStateMachineApplier(machine, codec));
        }
        return assemble(
                config,
                appliers,
                settings,
                stateMachines.keySet(),
                stateMachines,
                queryCodec,
                readSettings);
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
        Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
        for (GroupId group : config.groups().keySet()) {
            machines.put(group, Objects.requireNonNull(factory.create(group), "StateMachine"));
        }
        return createTyped(config, machines, codec, queryCodec, settings, readSettings);
    }

    private static HyperRaftServer assemble(
            ServerConfig config,
            Map<GroupId, CommittedEntryApplier> appliers,
            TypedWriteSettings settings,
            Set<GroupId> typedGroups,
            Map<GroupId, StateMachine> stateMachines,
            QueryCodec queryCodec,
            ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Map<GroupId, LogStorage> logs = createLogs(config);
        Map<GroupId, SnapshotStorage> stores = createSnapshotStores(config);
        Map<GroupId, SnapshotStateMachine> capable = new LinkedHashMap<>();
        stateMachines.forEach((group, machine) -> {
            if (machine instanceof SnapshotStateMachine snapshotMachine) {
                capable.put(group, snapshotMachine);
            }
        });
        PeerTransport transport =
                PeerTransportFactory.create(config.node().endpoint(), config.transport());
        ApplyCoordinator apply =
                new ApplyCoordinator(
                        logs,
                        appliers,
                        settings.stateStripes(),
                        settings.maxEntriesPerDrain(),
                        readSettings.maxPendingReadsPerGroup());
        Map<GroupId, GroupMembership> bootstraps = new LinkedHashMap<>();
        config.groups().forEach((group, membership) -> bootstraps.put(group,
                membership.asGroupMembership()));
        HostedReplicas replicas = assembleReplicas(
                config, logs, stores, capable, transport, apply, readSettings);
        Map<GroupId, java.util.function.BiConsumer<GroupMembership, Long>> baselines =
                new LinkedHashMap<>();
        replicas.view().forEach((group, replica) -> baselines.put(group,
                replica::snapshotBaseline));
        SnapshotService snapshots = new SnapshotService(apply, capable, stores, logs,
                bootstraps, baselines);
        ClientService clients =
                ClientServiceFactory.create(
                        config,
                        typedGroups,
                        replicas.view(),
                        stateMachines,
                        apply,
                        settings,
                        queryCodec,
                        readSettings);
        PeerService peers = new PeerService(config.clusterId(), replicas, transport);
        ServerLifecycle lifecycle =
                new ServerLifecycle(
                        () -> new ServerResources(config.node().nodeId(), settings.stateStripes()),
                        apply,
                        snapshots,
                        peers,
                        clients);
        return new HyperRaftServer(config, replicas, apply, snapshots, clients, peers, lifecycle);
    }

    private static Map<GroupId, SnapshotStorage> createSnapshotStores(ServerConfig config) {
        Map<GroupId, SnapshotStorage> stores = new LinkedHashMap<>();
        for (GroupId group : config.groups().keySet()) {
            stores.put(group, new FileSnapshotStorage(
                    config.storage().directory(), config.node().nodeId(), group));
        }
        return stores;
    }

    private static Map<GroupId, LogStorage> createLogs(ServerConfig config) {
        Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
        for (GroupId group : config.groups().keySet()) {
            try {
                logs.put(
                        group,
                        new FileLogStorage(
                                config.storage().directory(), config.node().nodeId(), group));
            } catch (StorageIoFailure failure) {
                throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, 0, failure);
            } catch (RuntimeException failure) {
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
            }
        }
        return logs;
    }

    private static HostedReplicas assembleReplicas(
            ServerConfig config,
            Map<GroupId, LogStorage> logs,
            Map<GroupId, SnapshotStorage> stores,
            Map<GroupId, SnapshotStateMachine> machines,
            PeerTransport transport,
            ApplyCoordinator apply,
            ReadSettings reads) {
        Map<GroupId, ReplicaRuntime> replicas = new LinkedHashMap<>();
        for (var group : config.groups().entrySet()) {
            Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
            for (NodeId id : config.discovery().registry().clusterNodes()
                    .getOrDefault(config.clusterId(), java.util.Set.of())) {
                peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
            }
            GroupId id = group.getKey();
            replicas.put(
                    id,
                    new ReplicaRuntime(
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
                            machines.get(id)));
        }
        return new HostedReplicas(replicas);
    }
}
