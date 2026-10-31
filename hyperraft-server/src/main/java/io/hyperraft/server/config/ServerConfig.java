package io.hyperraft.server.config;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.observability.ObservationSettings;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.peer.TransportConfig;
import io.hyperraft.transport.codec.CodecFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ServerConfig(
        ClusterId clusterId,
        Node node,
        Map<GroupId, GroupMembership> groups,
        HyperRaftDiscovery discovery,
        ElectionConfig election,
        TransportConfig transport,
        StorageConfig storage,
        ObservationSettings observability,
        CodecFormat codec,
        GovernanceSettings governance,
        io.hyperraft.runtime.config.ReplicationWindowSettings replication
) {
    public ServerConfig {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(node, "node");
        groups = java.util.Collections.unmodifiableMap(
                new LinkedHashMap<>(Objects.requireNonNull(groups, "groups")));
        if (groups.isEmpty()) {
            throw new IllegalArgumentException("at least one Group is required");
        }
        Objects.requireNonNull(discovery, "discovery");
        Objects.requireNonNull(election, "election");
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(observability, "observability");
        Objects.requireNonNull(codec, "codec");
        Objects.requireNonNull(replication, "replication");
        Registry registry = Objects.requireNonNull(discovery.registry(), "registry");
        if (!node.equals(registry.nodes().get(node.nodeId()))) {
            throw new IllegalArgumentException("local Node conflicts with Discovery");
        }
        for (var group : groups.entrySet()) {
            Objects.requireNonNull(group.getKey(), "groupId");
            GroupMembership membership = Objects.requireNonNull(group.getValue(), "membership");
            if (!(membership.configuration() instanceof StableMembership)) {
                throw new IllegalArgumentException("bootstrap membership must be Stable");
            }
            if (!membership.contains(node.nodeId())) {
                throw new IllegalArgumentException("local node is not a participant of " + group.getKey());
            }
            if (!registry.clusterNodes().getOrDefault(clusterId, java.util.Set.of())
                    .containsAll(membership.configuration().participants())) {
                throw new IllegalArgumentException("Group voters must belong to the Cluster");
            }
            for (var member : membership.configuration().participants()) {
                if (!transport.provider().equals(
                        registry.transportProviders().get(member))) {
                    throw new IllegalArgumentException("voter transport provider mismatch");
                }
            }
        }
    }

    public ServerConfig(ClusterId clusterId, Node node, Map<GroupId, GroupMembership> groups,
                        HyperRaftDiscovery discovery, ElectionConfig election,
                        TransportConfig transport, StorageConfig storage,
                        ObservationSettings observability, CodecFormat codec, GovernanceSettings governance) {
        this(clusterId, node, groups, discovery, election, transport, storage, observability,
                codec, governance, io.hyperraft.runtime.config.ReplicationWindowSettings.defaults());
    }

    /**
     * Selects bounded replication experiments without changing the single-flight default.
     */
    public ServerConfig withReplication(io.hyperraft.runtime.config.ReplicationWindowSettings settings) {
        return new ServerConfig(clusterId, node, groups, discovery, election, transport, storage,
                observability, codec, governance, settings);
    }

    public ServerConfig(ClusterId clusterId, Node node, Map<GroupId, GroupMembership> groups,
                        HyperRaftDiscovery discovery, ElectionConfig election,
                        TransportConfig transport, StorageConfig storage,
                        ObservationSettings observability, CodecFormat codec) {
        this(clusterId, node, groups, discovery, election, transport, storage, observability, codec, null);
    }

    public ServerConfig(ClusterId clusterId, Node node,
                        Map<GroupId, GroupMembership> groups,
                        HyperRaftDiscovery discovery, ElectionConfig election,
                        TransportConfig transport, StorageConfig storage,
                        ObservationSettings observability) {
        this(clusterId, node, groups, discovery, election, transport, storage,
                observability, CodecFormat.RECORD);
    }

    /**
     * Returns a validated configuration selecting business encoding at startup.
     *
     * <p>The selection does not migrate existing encoded log entries.
     */
    public ServerConfig withCodec(CodecFormat format) {
        return new ServerConfig(clusterId, node, groups, discovery, election,
                transport, storage, observability, format, governance, replication);
    }

    /**
     * Binds one explicitly enrolled Control authority to every local lifecycle owner.
     */
    public ServerConfig withGovernance(GovernanceSettings settings) {
        return new ServerConfig(clusterId, node, groups, discovery, election,
                transport, storage, observability, codec, Objects.requireNonNull(settings), replication);
    }

    public ServerConfig(ClusterId clusterId, Node node,
                        Map<GroupId, GroupMembership> groups,
                        HyperRaftDiscovery discovery, ElectionConfig election,
                        TransportConfig transport, StorageConfig storage) {
        this(clusterId, node, groups, discovery, election, transport, storage,
                ObservationSettings.disabled());
    }

    public ServerConfig(ClusterId clusterId, Node node, GroupId groupId,
                        GroupMembership membership, HyperRaftDiscovery discovery,
                        ElectionConfig election, TransportConfig transport,
                        StorageConfig storage) {
        this(clusterId, node, Map.of(groupId, membership), discovery,
                election, transport, storage, ObservationSettings.disabled());
    }

    public GroupId groupId() {
        requireSingleGroup();
        return groups.keySet().iterator().next();
    }

    public GroupMembership membership() {
        requireSingleGroup();
        return groups.values().iterator().next();
    }

    private void requireSingleGroup() {
        if (groups.size() != 1) {
            throw new IllegalStateException("use groups() for a multi-Group Server");
        }
    }
}
