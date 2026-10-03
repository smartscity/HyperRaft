package io.hyperraft.spring.boot;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Converts bound properties to the existing MVP Server configuration; starts no resources. */
final class ServerConfigurationMapper {
    ServerConfig map(HyperRaftProperties properties) {
        ClusterId clusterId = new ClusterId(properties.getCluster().getId());
        NodeId localId = new NodeId(properties.getNode().getId());
        Endpoint localEndpoint = Endpoint.parse(properties.getNode().getEndpoint());
        String provider = properties.getTransport().getProvider();
        if (!"aeron".equals(provider)) {
            throw new IllegalArgumentException("unsupported transport provider: " + provider);
        }

        Registry registry = registry(properties, clusterId, provider);
        HyperRaftDiscovery discovery = () -> registry;
        Map<GroupId, Membership> groups = groups(properties, registry.nodes().keySet());
        ElectionConfig election =
                new ElectionConfig(
                        properties.getElection().getTimeoutMin(),
                        properties.getElection().getTimeoutMax(),
                        properties.getElection().getHeartbeatInterval());
        AeronTransportConfig transport = transport(properties, localId);
        return new ServerConfig(
                clusterId,
                new Node(localId, localEndpoint),
                groups,
                discovery,
                election,
                transport,
                new StorageConfig(Path.of(properties.getStorage().getDirectory())));
    }

    private Registry registry(
            HyperRaftProperties properties, ClusterId clusterId, String provider) {
        Map<NodeId, Node> nodes = new HashMap<>();
        Map<NodeId, String> providers = new HashMap<>();
        for (var peer : properties.getPeers().entrySet()) {
            NodeId peerId = new NodeId(peer.getKey());
            if (nodes.put(peerId, new Node(peerId, parsePeerEndpoint(peer.getValue()))) != null) {
                throw new IllegalArgumentException("duplicate peer: " + peerId.value());
            }
            providers.put(peerId, provider);
        }
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("at least one peer is required");
        }
        Registry registry =
                new Registry(Map.of(clusterId, Set.copyOf(nodes.keySet())), nodes, providers);
        return registry;
    }

    private Map<GroupId, Membership> groups(HyperRaftProperties properties, Set<NodeId> nodes) {
        Map<GroupId, Membership> groups = new LinkedHashMap<>();
        List<HyperRaftProperties.Group> configuredGroups = properties.getGroups();
        if (configuredGroups == null || configuredGroups.isEmpty()) {
            if (properties.getGroupId() == null) {
                throw new IllegalArgumentException("at least one Group is required");
            }
            groups.put(new GroupId(properties.getGroupId()), membership(nodes));
        } else {
            if (properties.getGroupId() != null) {
                throw new IllegalArgumentException("configure groups or group-id, not both");
            }
            for (HyperRaftProperties.Group group : configuredGroups) {
                GroupId id = new GroupId(group.getGroupId());
                List<String> voters = group.getVoters();
                if (voters == null || voters.isEmpty()) {
                    throw new IllegalArgumentException("Group voters are required: " + id);
                }
                Set<NodeId> voterIds = new LinkedHashSet<>();
                for (String voter : voters) {
                    if (!voterIds.add(new NodeId(voter))) {
                        throw new IllegalArgumentException("duplicate Group voter: " + voter);
                    }
                }
                if (groups.putIfAbsent(id, membership(voterIds)) != null) {
                    throw new IllegalArgumentException("duplicate Group: " + id);
                }
            }
        }
        return groups;
    }

    private AeronTransportConfig transport(HyperRaftProperties properties, NodeId localId) {
        String directory = properties.getTransport().getAeronDirectory();
        if (directory == null || directory.isBlank()) {
            String safeNodeId =
                    Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(localId.value().getBytes(StandardCharsets.UTF_8));
            directory =
                    Path.of(properties.getStorage().getDirectory(), ".aeron", safeNodeId)
                            .toString();
        }
        return new AeronTransportConfig(
                directory,
                properties.getTransport().getPeerStreamId(),
                properties.getTransport().getOutboundCapacity(),
                properties.getTransport().getSendTimeoutMillis(),
                properties.getTransport().isEmbeddedDriver());
    }

    private static Endpoint parsePeerEndpoint(String address) {
        if (address != null && address.startsWith("aeron:udp?endpoint=")) {
            return Endpoint.parse(address.substring("aeron:udp?endpoint=".length()));
        }
        return Endpoint.parse(address);
    }

    private static Membership membership(Set<NodeId> voters) {
        return Membership.stable(
                0,
                voters.stream()
                        .map(id -> new Member(id, MembershipRole.VOTER))
                        .collect(Collectors.toSet()));
    }
}
