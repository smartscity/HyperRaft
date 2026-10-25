package io.hyperraft.benchmark;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.replica.ReplicaView;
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
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;

/** One real Aeron cluster per iteration; every Group has distinct replica state. */
public final class BenchmarkCluster implements BenchmarkTarget {
    public static final ClusterId CLUSTER = new ClusterId("benchmark-cluster");
    private final Path root;
    private final MediaDriver driver;
    private final List<NodeId> nodeIds = new ArrayList<>();
    private final List<GroupId> groupIds = new ArrayList<>();
    private final List<HyperRaftServer> servers = new ArrayList<>();
    private final Map<String, CounterStateMachine> counters = new ConcurrentHashMap<>();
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
        Set<NodeId> members = new HashSet<>();
        for (int i = 0; i < nodeCount; i++) {
            NodeId id = new NodeId("node-" + (i + 1));
            nodeIds.add(id);
            nodes.put(id, new Node(id, new Endpoint("127.0.0.1", freePort())));
            providers.put(id, "aeron");
            members.add(id);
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
        Map<GroupId, GroupMembership> groups = new LinkedHashMap<>();
        for (GroupId id : groupIds) groups.put(id, GroupMembership.bootstrap(GroupMembershipConfig.voters(members)));
        try {
            for (NodeId id : nodeIds) {
                Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
                for (GroupId group : groupIds) {
                    CounterStateMachine machine = new CounterStateMachine();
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
    public CounterStateMachine counter(NodeId node, GroupId group) {
        return counters.get(key(node, group));
    }

    public HyperRaftClient client(int maxInflight) {
        return HyperRaftClient.builder().clusterId(CLUSTER).discovery(discovery)
                .transport(transport).bootstrapNodes(nodeIds)
                .commandCodec(new CounterCodec())
                .maxInflightRequests(maxInflight)
                .defaultTimeout(Duration.ofSeconds(30)).build();
    }

    /**
     * Adapts the native public client without changing its completion semantics.
     */
    @Override
    public BenchmarkWriteClient writeClient(int maxInflight) {
        HyperRaftClient client = client(maxInflight);
        return new BenchmarkWriteClient() {
            @Override
            public java.util.concurrent.CompletionStage<Long> execute(
                    GroupId group, IncrementCommand command) {
                return client.execute(group, command);
            }

            @Override
            public int inflightCount() {
                return client.inflightCount();
            }

            @Override
            public void close() {
                client.close();
            }
        };
    }

    /**
     * Samples native diagnostics without moving their state into the load driver.
     */
    @Override
    public BenchmarkObservation observe() {
        long committed = 0;
        long applied = 0;
        long elections = 0;
        int pending = 0;
        int backlog = 0;
        int queued = 0;
        String failure = null;
        for (GroupId group : groupIds) {
            NodeId leader = leader(group);
            for (HyperRaftServer server : servers) {
                ReplicaView view = server.view(group);
                var apply = server.applyView(group);
                elections += view.electionRound();
                if (view.failure() != null) {
                    failure = view.failure();
                }
                if (view.nodeId().equals(leader)) {
                    committed += view.commitIndex();
                    applied += apply.appliedIndex();
                }
                pending += server.pendingWrites(group);
                backlog += Math.max(0, apply.commitIndex() - apply.appliedIndex());
                if (apply.pendingApply()) {
                    queued++;
                }
            }
        }
        return new BenchmarkObservation(committed, applied, elections,
                pending, backlog, queued, failure);
    }

    public void awaitLeaders(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (groupIds.stream().allMatch(group -> leader(group) != null)) return;
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        List<String> unresolved = groupIds.stream().filter(group -> leader(group) == null)
                .limit(3).map(group -> group.value() + "=" + servers.stream()
                        .map(server -> server.view(group).toString()).toList())
                .toList();
        long unresolvedCount = groupIds.stream().filter(group -> leader(group) == null).count();
        throw new IllegalStateException("leader election timed out; unresolved="
                + unresolvedCount + "/" + groupIds.size() + "; examples=" + unresolved);
    }

    public NodeId leader(GroupId group) {
        NodeId elected = null;
        for (HyperRaftServer server : servers) {
            ReplicaView view = server.view(group);
            if (view.role() == ReplicaRole.LEADER) {
                if (elected != null) return null;
                elected = view.nodeId();
            }
        }
        return elected;
    }

    public Map<GroupId, String> leadership() {
        Map<GroupId, String> result = new LinkedHashMap<>();
        for (GroupId group : groupIds) {
            NodeId leader = leader(group);
            if (leader == null) throw new IllegalStateException("unstable leader: " + group);
            for (HyperRaftServer server : servers) {
                ReplicaView view = server.view(group);
                if (!view.running() || view.failure() != null) {
                    throw new IllegalStateException("failed replica: " + view);
                }
                if (view.nodeId().equals(leader)) {
                    result.put(group, leader.value() + ":" + view.currentTerm());
                }
            }
        }
        return result;
    }

    public void verify(Map<GroupId, Long> expected, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            boolean all = true;
            for (NodeId node : nodeIds) {
                for (GroupId group : groupIds) {
                    if (counter(node, group).value() != expected.getOrDefault(group, 0L)) {
                        all = false;
                    }
                }
            }
            if (all) return;
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new IllegalStateException("counter mismatch: expected=" + expected
                + ", observed=" + counterValues());
    }

    /** Uncertain client outcomes may apply once; all replicas must still agree. */
    public void verifyAmbiguous(Map<GroupId, Long> expected,
                                Map<GroupId, LongAdder> ambiguous,
                                Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            boolean all = true;
            for (GroupId group : groupIds) {
                long minimum = expected.getOrDefault(group, 0L);
                long maximum = Math.addExact(minimum, ambiguous.get(group).sum());
                Long first = null;
                for (NodeId node : nodeIds) {
                    long value = counter(node, group).value();
                    if (value < minimum || value > maximum
                            || first != null && value != first) all = false;
                    if (first == null) first = value;
                }
            }
            if (all) return;
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new IllegalStateException("counter mismatch after uncertain writes: "
                + "expected minimum=" + expected + ", unknown outcomes="
                + ambiguous.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                        Map.Entry::getKey, entry -> entry.getValue().sum()))
                + ", observed=" + counterValues());
    }

    private Map<String, Long> counterValues() {
        Map<String, Long> values = new LinkedHashMap<>();
        for (NodeId node : nodeIds) {
            for (GroupId group : groupIds) {
                values.put(key(node, group), counter(node, group).value());
            }
        }
        return values;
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

    public record IncrementCommand(long delta, byte[] padding) implements Command<Long> { }

    public static final class CounterStateMachine implements StateMachine {
        private final CounterValue counter = new CounterValue();
        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            if (!(command instanceof IncrementCommand increment)) {
                throw new IllegalArgumentException("unsupported counter command");
            }
            return (R) Long.valueOf(counter.increment(increment.delta()));
        }
        @Override public <R> R query(io.hyperraft.core.query.Query<R> query) {
            throw new UnsupportedOperationException("benchmark does not issue Queries");
        }
        public long value() { return counter.value(); }
    }
}
