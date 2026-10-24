package io.hyperraft.benchmark;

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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Immutable, run-scoped endpoint and process configuration.
 *
 * <p>Only the benchmark launcher writes this private Properties file. The
 * topology supplies discovery and bootstrap membership; it never changes live
 * Raft state. A bounded lifetime also stops orphaned servers after launcher loss.
 */
record BenchmarkDeployment(String runId, String token, Path root,
                           List<ServerEndpoint> servers, Endpoint replyEndpoint,
                           int groups, int stripes, int nodeIndex, int lifetimeSeconds) {
    static BenchmarkDeployment read(Path path) throws IOException {
        Properties properties = new Properties();
        try (var input = Files.newBufferedReader(path)) {
            properties.load(input);
        }
        Set<String> keys = new HashSet<>(Set.of("runId", "token", "root", "nodes",
                "groups", "stripes", "nodeIndex", "lifetimeSeconds", "client.host", "client.port"));
        int count = integer(properties, "nodes", 3, 5);
        if (count != 3 && count != 5) {
            throw new IllegalArgumentException("requires 3 or 5 servers");
        }
        List<ServerEndpoint> servers = new ArrayList<>();
        Set<String> addresses = new HashSet<>();
        for (int i = 1; i <= count; i++) {
            String prefix = "node." + i + ".";
            keys.addAll(Set.of(prefix + "host", prefix + "port", prefix + "controlPort"));
            Endpoint endpoint = new Endpoint(host(properties, prefix + "host"),
                    integer(properties, prefix + "port", 1024, 65535));
            int controlPort = integer(properties, prefix + "controlPort", 1024, 65535);
            if (!addresses.add(endpoint.host() + ":" + endpoint.port())
                    || !addresses.add(endpoint.host() + ":" + controlPort)) {
                throw new IllegalArgumentException("duplicate endpoint");
            }
            servers.add(new ServerEndpoint(new Node(new NodeId("node-" + i), endpoint), controlPort));
        }
        if (!properties.stringPropertyNames().equals(keys)) {
            throw new IllegalArgumentException("unexpected or missing deployment properties");
        }
        String runId = properties.getProperty("runId");
        String token = properties.getProperty("token");
        if (!runId.matches("[a-f0-9]{32}") || !token.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("invalid run identity");
        }
        Path root = Path.of(properties.getProperty("root"));
        if (!root.isAbsolute()) {
            throw new IllegalArgumentException("process root must be absolute");
        }
        Endpoint reply = new Endpoint(host(properties, "client.host"),
                integer(properties, "client.port", 1024, 65535));
        if (addresses.contains(reply.host() + ":" + reply.port())) {
            throw new IllegalArgumentException("client endpoint overlaps a server");
        }
        return new BenchmarkDeployment(runId, token, root, List.copyOf(servers), reply,
                integer(properties, "groups", 1, 100), integer(properties, "stripes", 1, 16),
                integer(properties, "nodeIndex", 0, count),
                integer(properties, "lifetimeSeconds", 30, 21600));
    }

    private static int integer(Properties properties, String key, int min, int max) {
        int value = Integer.parseInt(properties.getProperty(key));
        if (value < min || value > max) {
            throw new IllegalArgumentException("out of range: " + key);
        }
        return value;
    }

    private static String host(Properties properties, String key) {
        String value = properties.getProperty(key);
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
                || value.equals("0.0.0.0")) {
            throw new IllegalArgumentException("requires a concrete IPv4 address or DNS host: " + key);
        }
        return value;
    }

    ClusterId clusterId() {
        return new ClusterId("benchmark-" + runId);
    }

    List<GroupId> groupIds() {
        List<GroupId> result = new ArrayList<>();
        for (int i = 1; i <= groups; i++) {
            result.add(new GroupId("group-" + i));
        }
        return List.copyOf(result);
    }

    List<NodeId> nodeIds() {
        return servers.stream().map(server -> server.node().nodeId()).toList();
    }

    HyperRaftDiscovery discovery() {
        Map<NodeId, Node> nodes = new LinkedHashMap<>();
        Map<NodeId, String> providers = new LinkedHashMap<>();
        servers.forEach(server -> {
            nodes.put(server.node().nodeId(), server.node());
            providers.put(server.node().nodeId(), "aeron");
        });
        Registry registry = new Registry(Map.of(clusterId(), Set.copyOf(nodeIds())), nodes, providers);
        return () -> registry;
    }

    Map<GroupId, Membership> memberships() {
        Set<Member> members = new HashSet<>();
        nodeIds().forEach(node -> members.add(new Member(node, MembershipRole.VOTER)));
        Map<GroupId, Membership> result = new LinkedHashMap<>();
        groupIds().forEach(group -> result.put(group, Membership.stable(0, members)));
        return result;
    }

    Map<String, Object> measurementMetadata(String role) {
        return Map.of("measurementVersion", "hyperraft-counter-process-v1",
                "topology", "independent-process-aeron-udp",
                "isolation", "UNKNOWN", "resourceMetricsScope", role + "-jvm",
                "observationPolicy", "authenticated-http;sequential;100ms-caller-poll;no-hot-path-I/O",
                "processId", ProcessHandle.current().pid(), "runId", runId);
    }

    /**
     * Pairs a Raft UDP endpoint with a read-only benchmark diagnostics TCP port.
     */
    record ServerEndpoint(Node node, int controlPort) {
    }
}
