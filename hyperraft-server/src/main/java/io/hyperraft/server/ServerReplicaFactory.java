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
        FileLogStorage opened = new FileLogStorage(config.storage().directory(),
                config.node().nodeId(), groupId, config.storage().segmentBytes(),
                TracedLogIo.wrap(ioObserver, config.node().nodeId().value(), groupId.value()));
        SnapshotStorage store = new FileSnapshotStorage(config.storage().directory(),
                config.node().nodeId(), groupId);
        CommittedEntryApplier applier = machine == null ? entry -> {}
                : new TypedStateMachineApplier(machine,
                        Objects.requireNonNull(codec, "CommandCodec"));
        applier = new TracedCommittedEntryApplier(applier, config.node().nodeId().value(), groupId.value());
        if (observability.enabled()) {
            applier = new ObservedCommittedEntryApplier(applier, observability.state());
        }
        // State only reads this log. Reserve its bounded slot before binding
        // observations so a rejected or duplicate registration owns nothing to release.
        apply.register(groupId, opened, applier);
        ReplicaObservation observation = ReplicaObservation.disabled();
        try {
            LogStorage log = observability.enabled()
                    ? new ObservedLogStorage(opened, observability.registry(),
                            observability.storageSegments().group(groupId)) : opened;
            observation = observability.replica(groupId, reads.maxPendingReadsPerGroup());
            ReplicaRuntime replica = new ReplicaRuntime(config.clusterId(), groupId,
                    config.node().nodeId(), seed, peerEndpoints(), config.election(),
                    new FileElectionMetadataStorage(config.storage().directory(),
                            config.node().nodeId(), groupId),
                    log, transport, apply, reads, store,
                    machine instanceof SnapshotStateMachine snapshot ? snapshot : null,
                    observation, config.governance() == null ? null : config.governance().authorityId(), admissionFloor)
                    .configureAppends(appends).configureReplication(config.replication());
            if (machine != null) {
                machineOwners.put(machine, groupId);
            }
            return new PreparedReplica(replica, log, store, machine);
        } catch (RuntimeException | Error failure) {
            observation.close();
            observability.unregister(groupId);
            apply.unregister(groupId);
            throw failure;
        }
    }

    synchronized void unregister(GroupId groupId) {
        apply.unregister(groupId);
        machineOwners.entrySet().removeIf(entry -> entry.getValue().equals(groupId));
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
