package io.hyperraft.spring.boot;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Builds an immutable discovery registry from configured peer addresses.
 */
final class DiscoveryPropertiesMapper {
    Registry map(HyperRaftProperties properties, ClusterId clusterId, String provider) {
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
        return new Registry(Map.of(clusterId, Set.copyOf(nodes.keySet())), nodes, providers);
    }

    private static Endpoint parsePeerEndpoint(String address) {
        if (address != null && address.startsWith("aeron:udp?endpoint=")) {
            return Endpoint.parse(address.substring("aeron:udp?endpoint=".length()));
        }
        return Endpoint.parse(address);
    }
}
