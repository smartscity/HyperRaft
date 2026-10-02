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
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnProperty(prefix = "hyperraft.cluster", name = "id")
@EnableConfigurationProperties(HyperRaftProperties.class)
public class HyperRaftAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public HyperRaftServer hyperRaftServer(HyperRaftProperties properties) {
        ClusterId clusterId = new ClusterId(properties.getCluster().getId());
        NodeId localId = new NodeId(properties.getNode().getId());
        GroupId groupId = new GroupId(properties.getGroupId());
        Endpoint localEndpoint = Endpoint.parse(properties.getNode().getEndpoint());
        String provider = properties.getTransport().getProvider();
        if (!"aeron".equals(provider)) {
            throw new IllegalArgumentException("unsupported transport provider: " + provider);
        }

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
        Registry registry = new Registry(Map.of(clusterId, Set.copyOf(nodes.keySet())),
                nodes, providers);
        HyperRaftDiscovery discovery = () -> registry;
        Membership membership = Membership.stable(0, nodes.keySet().stream()
                .map(id -> new Member(id, MembershipRole.VOTER))
                .collect(Collectors.toSet()));
        ElectionConfig election = new ElectionConfig(
                properties.getElection().getTimeoutMin(),
                properties.getElection().getTimeoutMax(),
                properties.getElection().getHeartbeatInterval());
        String directory = properties.getTransport().getAeronDirectory();
        if (directory == null || directory.isBlank()) {
            String safeNodeId = Base64.getUrlEncoder().withoutPadding().encodeToString(
                    localId.value().getBytes(StandardCharsets.UTF_8));
            directory = Path.of(properties.getStorage().getDirectory(),
                    ".aeron", safeNodeId).toString();
        }
        AeronTransportConfig transport = new AeronTransportConfig(
                directory,
                properties.getTransport().getPeerStreamId(),
                properties.getTransport().getOutboundCapacity(),
                properties.getTransport().getSendTimeoutMillis(),
                properties.getTransport().isEmbeddedDriver());
        ServerConfig config = new ServerConfig(clusterId,
                new Node(localId, localEndpoint), groupId, membership,
                discovery, election, transport,
                new StorageConfig(Path.of(properties.getStorage().getDirectory())));
        return HyperRaftServer.create(config);
    }

    @Bean
    @ConditionalOnMissingBean
    public HyperRaftLifecycle hyperRaftLifecycle(HyperRaftServer server) {
        return new HyperRaftLifecycle(server);
    }

    private static Endpoint parsePeerEndpoint(String address) {
        if (address != null && address.startsWith("aeron:udp?endpoint=")) {
            return Endpoint.parse(address.substring("aeron:udp?endpoint=".length()));
        }
        return Endpoint.parse(address);
    }
}
