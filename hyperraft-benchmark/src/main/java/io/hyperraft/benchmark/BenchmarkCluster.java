package io.hyperraft.benchmark;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.io.IOException;
import java.net.DatagramSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** One real Aeron cluster per iteration; every Group has distinct replica state. */
public final class BenchmarkCluster extends BenchmarkTarget {
    public static final ClusterId CLUSTER = new ClusterId("benchmark-cluster");
    private final Path root;
    private final MediaDriver driver;
    private final List<NodeId> nodeIds = new ArrayList<>();
    private final List<GroupId> groupIds = new ArrayList<>();
    private final List<HyperRaftServer> servers = new ArrayList<>();
    private final Map<String, CounterWorkload> counters = new ConcurrentHashMap<>();
    private final HyperRaftDiscovery discovery;
    private final AeronTransportConfig transport;
    private final int stripes;

    public BenchmarkCluster(Path root, int nodeCount, int groupCount, int stripes) {
        if ((nodeCount != 3 && nodeCount != 5) || groupCount < 1 || stripes < 1) {
            throw new IllegalArgumentException("invalid topology");
        }
        this.root = root;
        this.stripes = stripes;
        Map<NodeId, Node> nodes = new LinkedHashMap<>();
        Map<NodeId, String> providers = new HashMap<>();
        Set<Member> members = new HashSet<>();
        for (int i = 0; i < nodeCount; i++) {
            NodeId id = new NodeId("node-" + (i + 1));
            nodeIds.add(id);
            nodes.put(id, new Node(id, new Endpoint("127.0.0.1", freePort())));
            providers.put(id, "aeron");
            members.add(new Member(id, MembershipRole.VOTER));
        }
        for (int i = 0; i < groupCount; i++) {
            groupIds.add(new GroupId("group-" + (i + 1)));
        }
        Registry registry = new Registry(Map.of(CLUSTER, Set.copyOf(nodeIds)), nodes, providers);
        discovery = () -> registry;
        String aeronDirectory = root.resolve("aeron").toString();
        driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                .aeronDirectoryName(aeronDirectory)
                .threadingMode(ThreadingMode.SHARED).dirDeleteOnShutdown(true));
        transport = new AeronTransportConfig(aeronDirectory, 2001, 2048, 2000, false);
        Map<GroupId, Membership> groups = new LinkedHashMap<>();
        for (GroupId id : groupIds) groups.put(id, Membership.stable(0, members));
        try {
            for (NodeId id : nodeIds) {
                Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
                for (GroupId group : groupIds) {
                    CounterWorkload machine = new CounterWorkload();
                    counters.put(key(id, group), machine);
                    machines.put(group, machine);
                }
                Duration electionMin = groupCount >= 100
                        ? Duration.ofSeconds(30) : Duration.ofSeconds(3);
                Duration electionMax = groupCount >= 100
                        ? Duration.ofSeconds(60) : Duration.ofSeconds(6);
                ServerConfig config = new ServerConfig(CLUSTER, nodes.get(id), groups,
                        discovery, new ElectionConfig(electionMin, electionMax,
                        Duration.ofMillis(100)), transport,
                        new StorageConfig(root.resolve("storage")));
                HyperRaftServer server = HyperRaftServer.createTyped(config, machines,
                        new CounterCodec(), new TypedWriteSettings(stripes, 64,
                        256, Duration.ofSeconds(30)));
                servers.add(server);
                server.start();
            }
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private static int freePort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String key(NodeId node, GroupId group) {
        return node.value() + "/" + group.value();
    }

    public List<GroupId> groups() { return List.copyOf(groupIds); }
    public List<NodeId> nodes() { return List.copyOf(nodeIds); }
    public List<HyperRaftServer> servers() { return List.copyOf(servers); }
    public CounterWorkload counter(NodeId node, GroupId group) {
        return counters.get(key(node, group));
    }

    public HyperRaftClient client(int maxInflight) {
        return HyperRaftClient.builder().clusterId(CLUSTER).discovery(discovery)
                .transport(transport).bootstrapNodes(nodeIds)
                .commandCodec(new CounterCodec())
                .maxInflightRequests(maxInflight)
                .defaultTimeout(Duration.ofSeconds(30)).build();
    }

    @Override
    List<ReplicaSample> observations() {
        List<ReplicaSample> samples = new ArrayList<>();
        for (HyperRaftServer server : servers) {
            for (GroupId group : groupIds) {
                NodeId node = server.view(group).nodeId();
                samples.add(ReplicaSample.capture(server, group, counter(node, group).value()));
            }
        }
        return List.copyOf(samples);
    }

    @Override public void close() {
        for (HyperRaftServer server : servers) server.close();
        driver.close();
        // Iteration data is transient; reports are stored outside this root.
        try (var files = Files.walk(root)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                try { Files.deleteIfExists(path); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }

}
