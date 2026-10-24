package io.hyperraft.spring.boot;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;

import java.nio.file.Path;
import java.util.Map;

/**
 * Assembles server configuration from bound Spring properties.
 *
 * <p>Peer discovery, group membership, and transport settings are converted by
 * their owning mappers. This adapter creates no runtime resources and exposes
 * no Spring types outside the starter module.
 */
final class ServerConfigurationMapper {
    private final DiscoveryPropertiesMapper peers = new DiscoveryPropertiesMapper();
    private final GroupPropertiesMapper memberships = new GroupPropertiesMapper();
    private final AeronPropertiesMapper transports = new AeronPropertiesMapper();

    ServerConfig map(HyperRaftProperties properties) {
        ClusterId clusterId = new ClusterId(properties.getCluster().getId());
        NodeId localId = new NodeId(properties.getNode().getId());
        Endpoint localEndpoint = Endpoint.parse(properties.getNode().getEndpoint());
        AeronTransportConfig transport = transports.map(properties, localId);
        Registry registry =
                peers.map(properties, clusterId, properties.getTransport().getProvider());
        HyperRaftDiscovery discovery = () -> registry;
        Map<GroupId, GroupMembership> groups = memberships.map(properties, registry.nodes().keySet());
        ElectionConfig election =
                new ElectionConfig(
                        properties.getElection().getTimeoutMin(),
                        properties.getElection().getTimeoutMax(),
                        properties.getElection().getHeartbeatInterval());
        ServerConfig config = new ServerConfig(
                clusterId,
                new Node(localId, localEndpoint),
                groups,
                discovery,
                election,
                transport,
                new StorageConfig(Path.of(properties.getStorage().getDirectory()),
                        properties.getStorage().getSegmentBytes()))
                .withCodec(properties.getCodec());
        var governance = properties.getGovernance();
        if (governance.getAuthorityId() == null) {
            if (governance.isInitialize()) {
                throw new IllegalArgumentException("governance initialization requires authority-id");
            }
            return config;
        }
        return config.withGovernance(new io.hyperraft.server.config.GovernanceSettings(
                governance.getAuthorityId(), governance.isInitialize()));
    }
}
