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
    private final BenchmarkNodeFleet fleet;
    private final List<NodeId> nodeIds = new ArrayList<>();
    private final List<GroupId> groupIds = new ArrayList<>();
    private final List<HyperRaftServer> servers = new ArrayList<>();
    private final Map<String, CounterStateMachine> counters = new ConcurrentHashMap<>();
    private final HyperRaftDiscovery discovery;
    private final AeronTransportConfig transport;
    private final int stripes;
    private final io.hyperraft.transport.codec.CommandCodec commandCodec;
    private final Map<String, String> diagnostics = new LinkedHashMap<>();

    public BenchmarkCluster(Path root, int nodeCount, int groupCount, int stripes) {
        this(root, nodeCount, groupCount, stripes, new CounterCodec());
    }

    /**
     * Composes an iteration with one thread-safe business encoding strategy.
     * The caller must use an isolated data root for each encoding.
     */
    public BenchmarkCluster(Path root, int nodeCount, int groupCount, int stripes,
                            io.hyperraft.transport.codec.CommandCodec commandCodec) {
        this.commandCodec = java.util.Objects.requireNonNull(commandCodec, "commandCodec");
        this.stripes = stripes;
        fleet = new BenchmarkNodeFleet(root, nodeCount, groupCount, stripes, (node, group) -> {
            CounterStateMachine machine = new CounterStateMachine();
            counters.put(key(node, group), machine);
            return machine;
        }, commandCodec);
        nodeIds.addAll(fleet.nodes());
        groupIds.addAll(fleet.groups());
        servers.addAll(fleet.servers());
        discovery = fleet.discovery();
        transport = fleet.transport();
    }

    @Override
    public void captureDiagnostics(String boundary) {
        if (!Boolean.getBoolean("benchmark.observe")) {
            return;
        }
        for (int i = 0; i < servers.size(); i++) {
            var address = servers.get(i).metricsAddress();
            try {
                var connection = new java.net.URI("http://127.0.0.1:" + address.getPort()
                        + "/metrics").toURL().openConnection();
                connection.setConnectTimeout(2000);
                connection.setReadTimeout(2000);
                try (var input = connection.getInputStream()) {
                    diagnostics.put(nodeIds.get(i).value() + "-" + boundary + ".prom",
                            new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
            } catch (Exception failure) {
                throw new IllegalStateException("unable to capture node metrics", failure);
            }
        }
    }

    @Override
    public Map<String, String> diagnostics() {
        return Map.copyOf(diagnostics);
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
                .commandCodec(commandCodec)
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
                return io.hyperraft.observability.ClientAttemptTrace.execute(
                        group.value(), () -> client.execute(group, command));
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

    @Override
    public void close() {
        fleet.close();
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
