package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Constructs and recovers one newly hosted Replica using Server-owned inputs.
 *
 * <p>The caller first persists hosting authorization. This factory registers
 * its State stripe before runtime recovery, then returns an unpublished
 * Replica for Snapshot and peer admission. It allocates no per-Group workers.
 */
final class ServerReplicaFactory {
    private final ServerConfig config;
    private final PeerTransport transport;
    private final ApplyCoordinator apply;
    private final ReadSettings reads;
    private final StateMachineFactory machines;
    private final CommandCodec codec;
    private final ServerObservability observability;
    private final io.hyperraft.runtime.config.AppendSettings appends;
    private final HostedLogs logs;
    private final IdentityHashMap<StateMachine, GroupId> machineOwners = new IdentityHashMap<>();

    ServerReplicaFactory(ServerConfig config, PeerTransport transport,
                         ApplyCoordinator apply, ReadSettings reads,
                         StateMachineFactory machines, CommandCodec codec,
                         Map<GroupId, StateMachine> activeMachines,
                         ServerObservability observability) {
        this(config, transport, apply, reads, machines, codec, activeMachines, observability,
                io.hyperraft.runtime.config.AppendSettings.defaults());
    }

    ServerReplicaFactory(ServerConfig config, PeerTransport transport,
                         ApplyCoordinator apply, ReadSettings reads,
                         StateMachineFactory machines, CommandCodec codec,
                         Map<GroupId, StateMachine> activeMachines,
                         ServerObservability observability,
                         io.hyperraft.runtime.config.AppendSettings appends) {
        this(config, transport, apply, reads, machines, codec, activeMachines,
                observability, appends, new HostedLogs(Math.max(1024, config.groups().size())));
    }

    ServerReplicaFactory(ServerConfig config, PeerTransport transport,
                         ApplyCoordinator apply, ReadSettings reads,
                         StateMachineFactory machines, CommandCodec codec,
                         Map<GroupId, StateMachine> activeMachines,
                         ServerObservability observability,
                         io.hyperraft.runtime.config.AppendSettings appends,
                         HostedLogs logs) {
        this.logs = Objects.requireNonNull(logs, "logs");
        this.appends = Objects.requireNonNull(appends, "appends");
        this.config = Objects.requireNonNull(config, "config");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.apply = Objects.requireNonNull(apply, "apply");
        this.reads = Objects.requireNonNull(reads, "reads");
        this.machines = machines;
        this.codec = codec;
        this.observability = Objects.requireNonNull(observability, "observability");
        Objects.requireNonNull(activeMachines, "activeMachines").forEach((group, machine) -> {
            if (machineOwners.put(machine, group) != null) {
                throw new IllegalArgumentException("StateMachine instance shared by Groups");
            }
        });
    }

    boolean typed() {
        return machines != null;
    }

    NodeId localNode() {
        return config.node().nodeId();
    }

    synchronized PreparedReplica prepare(GroupId groupId, GroupMembership seed) {
        return prepare(groupId, seed, -1);
    }

    synchronized PreparedReplica prepare(GroupId groupId, GroupMembership seed, long admissionFloor) {
        logs.requireAvailable(groupId);
        StateMachine machine = machines == null ? null
                : Objects.requireNonNull(machines.create(groupId), "StateMachine");
        if (machine != null && machineOwners.containsKey(machine)) {
            throw new IllegalArgumentException("StateMachine instance shared by Groups");
        }
        if (machine != null && !(machine instanceof SnapshotStateMachine)) {
            throw new IllegalArgumentException(
                    "dynamic typed Replica requires SnapshotStateMachine");
        }
        LogIoObserver ioObserver = observability.enabled()
                ? new ObservedLogIo(observability.storageIo()) : LogIoObserver.DISABLED;
        try (ServerAssemblyScope assembly = new ServerAssemblyScope()) {
            FileLogStorage opened = new FileLogStorage(config.storage().directory(),
                    config.node().nodeId(), groupId,
                    new io.hyperraft.storage.log.FileLogStorageOptions(config.storage().segmentBytes(),
                            TracedLogIo.wrap(ioObserver, config.node().nodeId().value(), groupId.value()),
                            logs.writeBuffers()));
            assembly.onFailure(opened::close);
            SnapshotStorage store = new FileSnapshotStorage(config.storage().directory(),
                    config.node().nodeId(), groupId);
            CommittedEntryApplier applier = machine == null ? entry -> {}
                    : new TypedStateMachineApplier(machine,
                            Objects.requireNonNull(codec, "CommandCodec"));
            applier = new TracedCommittedEntryApplier(applier, config.node().nodeId().value(), groupId.value());
            if (observability.enabled()) {
                applier = new ObservedCommittedEntryApplier(applier, observability.state());
            }
            // Only a successful registration acquires State ownership to retire.
            apply.register(groupId, opened, applier);
            assembly.onFailure(() -> apply.unregisterAndDrain(groupId).toCompletableFuture().join());
            assembly.onFailure(() -> observability.unregister(groupId));
            LogStorage log = observability.enabled()
                    ? new ObservedLogStorage(opened, observability.registry(),
                            observability.storageSegments().group(groupId)) : opened;
            ReplicaObservation observation = observability.replica(groupId, reads.maxPendingReadsPerGroup());
            assembly.onFailure(observation::close);
            ReplicaRuntime replica = new ReplicaRuntime(config.clusterId(), groupId,
                    config.node().nodeId(), seed, peerEndpoints(), config.election(),
                    new FileElectionMetadataStorage(config.storage().directory(),
                            config.node().nodeId(), groupId),
                    log, transport, apply, reads, store,
                    machine instanceof SnapshotStateMachine snapshot ? snapshot : null,
                    observation, config.governance() == null ? null : config.governance().authorityId(), admissionFloor)
                    .configureAppends(appends).configureReplication(config.replication());
            assembly.onFailure(() -> replica.stopAndDrain().toCompletableFuture().join());
            PreparedReplica prepared = new PreparedReplica(replica, log, store, machine);
            if (machine != null) {
                machineOwners.put(machine, groupId);
                assembly.onFailure(() -> machineOwners.remove(machine));
            }
            logs.retain(groupId, log);
            assembly.transferOwnership();
            return prepared;
        }
    }

    synchronized void unregister(GroupId groupId) {
        apply.unregisterAndDrain(groupId).toCompletableFuture().join();
        machineOwners.entrySet().removeIf(entry -> entry.getValue().equals(groupId));
        logs.release(groupId);
    }

    private Map<NodeId, Endpoint> peerEndpoints() {
        Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
        for (NodeId id : config.discovery().registry().clusterNodes()
                .getOrDefault(config.clusterId(), java.util.Set.of())) {
            peers.put(id, config.discovery().registry().nodes().get(id).endpoint());
        }
        return peers;
    }

    record PreparedReplica(ReplicaRuntime replica, LogStorage log,
                           SnapshotStorage store, StateMachine machine) {}
}
