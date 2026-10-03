package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.ServerResources;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.transport.peer.PeerTransport;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds the Server object graph; retains no lifecycle, request, or consensus state. */
final class ServerAssembler {
    private ServerAssembler() {
    }

    static HyperRaftServer create(ServerConfig config) {
        Map<GroupId, CommittedEntryApplier> noOp = new LinkedHashMap<>();
        for (GroupId groupId : config.groups().keySet()) {
            noOp.put(groupId, entry -> {
            });
        }
        return assemble(config, noOp, TypedWriteSettings.defaults(),
                Set.of(), Map.of(), new DefaultQueryCodec(), ReadSettings.defaults());
    }

    /** MVP-only internal Apply SPI; this does not define the business StateMachine API. */
    static HyperRaftServer create(ServerConfig config,
            Map<GroupId, CommittedEntryApplier> appliers,
            int stateStripes) {
        TypedWriteSettings defaults = TypedWriteSettings.defaults();
        return assemble(config, appliers,
                new TypedWriteSettings(stateStripes, defaults.maxEntriesPerDrain(),
                defaults.maxPendingWrites(),
                defaults.pendingTimeout()), Set.of(), Map.of(),
                new DefaultQueryCodec(), ReadSettings.defaults());
    }

    static HyperRaftServer createTyped(ServerConfig config,
            Map<GroupId, StateMachine> stateMachines) {
        return createTyped(config, stateMachines, new DefaultCommandCodec(),
                TypedWriteSettings.defaults());
    }

    static HyperRaftServer createTyped(ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec,
            TypedWriteSettings settings) {
        return createTyped(config, stateMachines, codec, new DefaultQueryCodec(),
                settings, ReadSettings.defaults());
    }

    static HyperRaftServer createTyped(ServerConfig config,
            Map<GroupId, StateMachine> stateMachines,
            CommandCodec codec, QueryCodec queryCodec,
            TypedWriteSettings settings,
            ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(stateMachines, "stateMachines");
        Objects.requireNonNull(codec, "codec");
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(queryCodec, "queryCodec");
        Objects.requireNonNull(readSettings, "readSettings");
        if (stateMachines.isEmpty() || !config.groups().keySet()
                .containsAll(stateMachines.keySet())) {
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
            appliers.put(groupId, machine == null ? entry -> {
            }
                    : new TypedStateMachineApplier(machine, codec));
        }
        return assemble(config, appliers, settings,
                stateMachines.keySet(), stateMachines, queryCodec, readSettings);
    }

    private static HyperRaftServer assemble(ServerConfig config,
            Map<GroupId, CommittedEntryApplier> appliers,
            TypedWriteSettings settings, Set<GroupId> typedGroups,
            Map<GroupId, StateMachine> stateMachines,
            QueryCodec queryCodec, ReadSettings readSettings) {
        Objects.requireNonNull(config, "config");
        PeerTransport transport = PeerTransportFactory.create(config.node().endpoint(), config.transport());
        Map<GroupId, LogStorage> logs = createLogs(config, typedGroups);
        ApplyCoordinator apply = new ApplyCoordinator(logs, appliers, settings.stateStripes(),
                settings.maxEntriesPerDrain(), readSettings.maxPendingReadsPerGroup());
        HostedReplicas replicas = assembleReplicas(config, logs, transport, apply, readSettings);
        ClientService clients = assembleClients(config, typedGroups, replicas, stateMachines,
                apply, settings, queryCodec, readSettings);
        PeerService peers = new PeerService(config.clusterId(), replicas, transport);
        ServerLifecycle lifecycle = new ServerLifecycle(
                () -> new ServerResources(config.node().nodeId(), settings.stateStripes()), apply, peers, clients);
        return new HyperRaftServer(config, replicas, apply, clients, peers, lifecycle);
    }

    private static Map<GroupId, LogStorage> createLogs(ServerConfig config, Set<GroupId> typedGroups) {
        Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
        for (GroupId group : config.groups().keySet()) {
            LogStorage log = new FileLogStorage(config.storage().directory(), config.node().nodeId(), group);
            if (typedGroups.contains(group) && log.commitIndex() > 0) {
                throw new IllegalStateException("RECOVERY_REQUIRED: " + group.value());
            }
            logs.put(group, log);
        }
        return logs;
    }

    private static HostedReplicas assembleReplicas(ServerConfig config, Map<GroupId, LogStorage> logs,
            PeerTransport transport, ApplyCoordinator apply,
            ReadSettings reads) {
        Map<GroupId, ReplicaRuntime> replicas = new LinkedHashMap<>();
        for (var group : config.groups().entrySet()) {
            Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
            for (var member : group.getValue().currentMembers()) {
                NodeId id = member.nodeId();
                peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
            }
            GroupId id = group.getKey();
            replicas.put(id, new ReplicaRuntime(config.clusterId(), id, config.node().nodeId(),
                    group.getValue(), peers, config.election(), new FileElectionMetadataStorage(
                    config.storage().directory(), config.node().nodeId(), id), logs.get(id), transport, apply, reads));
        }
        return new HostedReplicas(replicas);
    }

    private static ClientService assembleClients(ServerConfig config, Set<GroupId> typed,
            HostedReplicas replicas, Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply, TypedWriteSettings writes,
            QueryCodec codec, ReadSettings reads) {
        if (typed.isEmpty()) {
            return ClientService.NONE;
        }
        if (!(config.transport() instanceof AeronTransportConfig aeron)) {
            throw new IllegalArgumentException("Typed Write MVP requires Aeron transport");
        }
        var transport = new AeronWriteServer(config.node().endpoint(), aeron);
        var responses = new ClientResponses(transport);
        var writeTracker = new WriteCompletionTracker(replicas.view(), apply, writes.maxPendingWrites(),
                writes.pendingTimeout(), responses::write);
        var queryTracker = new QueryCompletionTracker(replicas.view(), machines, apply, codec, reads, responses::query);
        var router = new ClientRequestRouter(config.clusterId(), replicas.view().keySet(), typed,
                writeTracker, queryTracker, responses);
        return new TypedClientService(transport, router, writeTracker, queryTracker);
    }
}
