package io.hyperraft.server;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.storage.election.FileElectionMetadataStorage;
import io.hyperraft.storage.file.FileReplicaHostingCatalog.HostingSeed;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.peer.PeerTransport;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Recovers an unpublished Replica from its catalog seed and Server-owned resources.
 *
 * <p>Startup already owns a State registration for each Group. A dynamic
 * attachment instead reserves a slot before binding observations. Only the
 * live machine ownership index and dynamic factory survive startup.
 */
final class ServerReplicaFactory {
    private final ReplicaStorageFactory storage;
    private final PeerTransport transport;
    private final ApplyCoordinator apply;
    private final ReadSettings reads;
    private final AppendSettings appends;
    private final StateMachineFactory machines;
    private final CommandCodec codec;
    private final IdentityHashMap<StateMachine, GroupId> machineOwners = new IdentityHashMap<>();

    ServerReplicaFactory(ReplicaStorageFactory storage, PeerTransport transport,
                         ApplyCoordinator apply, ServerApplication application) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.apply = Objects.requireNonNull(apply, "apply");
        reads = application.reads();
        appends = application.writes().appends();
        machines = application.factory();
        codec = machines == null ? null : application.codecs().commands();
        application.machines().forEach((group, machine) -> machineOwners.put(machine, group));
    }

    boolean typed() {
        return machines != null;
    }

    NodeId localNode() {
        return storage.config().node().nodeId();
    }

    /**
     * Replays the durable history with identical fences, limits and protocol
     * settings for initial and dynamic Replicas. The caller owns the Group
     * observation until recovery succeeds.
     */
    ReplicaRuntime recover(GroupId group, HostingSeed seed, LogStorage log, SnapshotStorage store,
                           StateMachine machine, ReplicaObservation observation) {
        var config = storage.config();
        return new ReplicaRuntime(config.clusterId(), group, localNode(), seed.bootstrap(),
                peerEndpoints(), config.election(),
                new FileElectionMetadataStorage(config.storage().directory(), localNode(), group),
                log, transport, apply, reads, store,
                machine instanceof SnapshotStateMachine snapshot ? snapshot : null,
                observation, config.governance() == null ? null : config.governance().authorityId(),
                seed.admissionAfterConfigurationIndex())
                .configureAppends(appends)
                .configureReplication(config.replication());
    }

    /**
     * Reserves and recovers a dynamic Group under the hosting owner's lock.
     * A rejected registration must leave any existing Group's handles intact.
     */
    synchronized PreparedReplica prepare(GroupId groupId, HostingSeed seed) {
        StateMachine machine = newMachine(groupId);
        var opened = storage.open(groupId);
        var store = storage.snapshots(groupId);
        CommittedEntryApplier applier = machine == null ? entry -> {}
                : new TypedStateMachineApplier(machine, codec);
        var observability = storage.observability();
        apply.register(groupId, opened,
                TracedCommittedEntryApplier.observe(applier, localNode(), groupId, observability));
        ReplicaObservation observation = ReplicaObservation.disabled();
        try {
            LogStorage log = storage.observe(groupId, opened);
            observation = observability.replica(groupId, reads.maxPendingReadsPerGroup());
            var replica = recover(groupId, seed, log, store, machine, observation);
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

    private StateMachine newMachine(GroupId groupId) {
        if (machines == null) {
            return null;
        }
        StateMachine machine = Objects.requireNonNull(machines.create(groupId), "StateMachine");
        if (machineOwners.containsKey(machine)) {
            throw new IllegalArgumentException("StateMachine instance shared by Groups");
        }
        if (!(machine instanceof SnapshotStateMachine)) {
            throw new IllegalArgumentException("dynamic typed Replica requires SnapshotStateMachine");
        }
        return machine;
    }

    synchronized void unregister(GroupId groupId) {
        apply.unregister(groupId);
        machineOwners.entrySet().removeIf(entry -> entry.getValue().equals(groupId));
    }

    private Map<NodeId, Endpoint> peerEndpoints() {
        var config = storage.config();
        var registry = config.discovery().registry();
        Map<NodeId, Endpoint> peers = new LinkedHashMap<>();
        for (NodeId id : registry.clusterNodes().getOrDefault(config.clusterId(), Set.of())) {
            peers.put(id, registry.nodes().get(id).endpoint());
        }
        return peers;
    }

    record PreparedReplica(ReplicaRuntime replica, LogStorage log,
                           SnapshotStorage store, StateMachine machine) {}
}
