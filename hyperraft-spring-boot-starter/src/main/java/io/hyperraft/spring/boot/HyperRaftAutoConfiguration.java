package io.hyperraft.spring.boot;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@ConditionalOnProperty(prefix = "hyperraft.cluster", name = "id")
@EnableConfigurationProperties(HyperRaftProperties.class)
public class HyperRaftAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public HyperRaftServer hyperRaftServer(HyperRaftProperties properties,
                                          ObjectProvider<StateMachine> stateMachine,
                                          ObjectProvider<StateMachineFactory> stateMachineFactory,
                                          ObjectProvider<CommandCodec> commandCodec) {
        ClusterId clusterId = new ClusterId(properties.getCluster().getId());
        NodeId localId = new NodeId(properties.getNode().getId());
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
        Map<GroupId, Membership> groups = new LinkedHashMap<>();
        List<HyperRaftProperties.Group> configuredGroups = properties.getGroups();
        if (configuredGroups == null || configuredGroups.isEmpty()) {
            if (properties.getGroupId() == null) {
                throw new IllegalArgumentException("at least one Group is required");
            }
            groups.put(new GroupId(properties.getGroupId()), membership(nodes.keySet()));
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
                new Node(localId, localEndpoint), groups,
                discovery, election, transport,
                new StorageConfig(Path.of(properties.getStorage().getDirectory())));
        StateMachine machine = stateMachine.getIfAvailable();
        StateMachineFactory factory = stateMachineFactory.getIfAvailable();
        if (machine != null && factory != null) {
            throw new IllegalArgumentException(
                    "configure StateMachine or StateMachineFactory, not both");
        }
        if (machine == null && factory == null) {
            return HyperRaftServer.create(config);
        }
        Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
        if (machine != null) {
            if (groups.size() != 1) {
                throw new IllegalArgumentException(
                        "multiple Groups require StateMachineFactory");
            }
            machines.put(groups.keySet().iterator().next(), machine);
        } else {
            for (GroupId groupId : groups.keySet()) {
                machines.put(groupId, factory.create(groupId));
            }
        }
        CommandCodec codec = commandCodec.getIfAvailable();
        return HyperRaftServer.createTyped(config, machines,
                codec == null ? new DefaultCommandCodec() : codec,
                io.hyperraft.server.config.TypedWriteSettings.defaults());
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

    private static Membership membership(Set<NodeId> voters) {
        return Membership.stable(0, voters.stream()
                .map(id -> new Member(id, MembershipRole.VOTER))
                .collect(Collectors.toSet()));
    }
}
