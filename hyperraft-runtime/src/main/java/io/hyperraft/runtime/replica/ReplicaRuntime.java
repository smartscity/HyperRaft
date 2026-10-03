package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.election.ElectionState;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * Stable replica facade; protocol state and execution belong to the assembled
 * collaborators.
 */
public final class ReplicaRuntime implements AutoCloseable {
    private final ReplicaAgent agent;

    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            Membership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator) {
        this(
                clusterId,
                groupId,
                nodeId,
                membership,
                peerEndpoints,
                config,
                metadataStorage,
                log,
                transport,
                applyCoordinator,
                ReadSettings.defaults());
    }

    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            Membership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator,
            ReadSettings readSettings) {
        this(clusterId, groupId, nodeId, membership, peerEndpoints, config,
                metadataStorage, log, transport, applyCoordinator, readSettings, null, null);
    }

    /**
     * Assembles optional Snapshot storage and business capability before startup.
     */
    public ReplicaRuntime(
            ClusterId clusterId,
            GroupId groupId,
            NodeId nodeId,
            Membership membership,
            Map<NodeId, Endpoint> peerEndpoints,
            ElectionConfig config,
            ElectionMetadataStorage metadataStorage,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator applyCoordinator,
            ReadSettings readSettings,
            SnapshotStorage snapshots,
            SnapshotStateMachine snapshotMachine) {
        agent =
                ReplicaAssembler.assemble(
                        new ReplicaTopology(clusterId, groupId, nodeId, membership, peerEndpoints),
                        config,
                        metadataStorage,
                        log,
                        transport,
                        applyCoordinator,
                        readSettings,
                        snapshots,
                        snapshotMachine);
    }

    public synchronized void start(ExecutorService resources) {
        agent.start(resources);
    }

    public PeerAdmission onPeerMessage(PeerMessage message) {
        return agent.receive(message);
    }

    /**
     * Completes at local durability, before quorum commit or business apply.
     */
    public CompletableFuture<LogEntry> append(byte[] payload) {
        return agent.append(payload);
    }

    /**
     * Admits a Leader-only ReadIndex request; completion never implies apply.
     */
    public CompletableFuture<Long> readIndex(long deadlineNanos) {
        return agent.readIndex(deadlineNanos);
    }

    boolean step() {
        return agent.step();
    }

    public ReplicaView view() {
        return agent.view();
    }

    public ReplicaRole role() {
        return view().role();
    }

    public ElectionState electionState() {
        return agent.electionState();
    }

    public boolean running() {
        return agent.running();
    }

    public Optional<LogEntry> entry(long index) {
        return agent.entry(index);
    }

    public ReplicationProgress progress(NodeId peer) {
        return agent.progress(peer);
    }

    public synchronized void stop() {
        agent.stop();
    }

    @Override
    public void close() {
        stop();
    }
}
