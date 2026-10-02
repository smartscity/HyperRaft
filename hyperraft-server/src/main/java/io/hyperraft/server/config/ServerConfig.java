package io.hyperraft.server.config;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.peer.TransportConfig;
import java.util.Objects;

public record ServerConfig(
        ClusterId clusterId,
        Node node,
        GroupId groupId,
        Membership membership,
        HyperRaftDiscovery discovery,
        ElectionConfig election,
        TransportConfig transport,
        StorageConfig storage
) {
    public ServerConfig {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(discovery, "discovery");
        Objects.requireNonNull(election, "election");
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(storage, "storage");
        Registry registry = Objects.requireNonNull(discovery.registry(), "registry");
        if (!membership.isVoter(node.nodeId())) {
            throw new IllegalArgumentException("local node is not a Group voter");
        }
        if (!registry.clusterNodes().getOrDefault(clusterId, java.util.Set.of())
                .containsAll(membership.currentMembers().stream()
                        .map(member -> member.nodeId()).toList())) {
            throw new IllegalArgumentException("Group voters must belong to the Cluster");
        }
        if (!node.equals(registry.nodes().get(node.nodeId()))) {
            throw new IllegalArgumentException("local Node conflicts with Discovery");
        }
        for (var member : membership.currentMembers()) {
            if (!transport.provider().equals(
                    registry.transportProviders().get(member.nodeId()))) {
                throw new IllegalArgumentException("voter transport provider mismatch");
            }
        }
    }
}
