package io.hyperraft.integration;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.ApplyView;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

/** Real-Aeron, test-only facade for observable single-Group Raft behavior. */
final class RaftClusterHarness implements AutoCloseable {
    static final GroupId GROUP = new GroupId("acceptance-counter");
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));

    private final Map<NodeId, CounterStateMachine> counters = new ConcurrentHashMap<>();
    private final ClusterHarness cluster;
    private HyperRaftClient client;
    private boolean closed;

    RaftClusterHarness(Path temporary, int voters) {
        this(temporary, voters, 0);
    }

    RaftClusterHarness(Path temporary, int nodes, int voters, int snapshotPaddingBytes) {
        this(temporary, nodes, voters, snapshotPaddingBytes, null);
    }

    RaftClusterHarness(Path temporary, int nodes, int voters, int snapshotPaddingBytes,
                       FaultNetwork faults) {
        BiFunction<NodeId, GroupId, StateMachine> factory = (node, group) -> {
            CounterStateMachine counter = new CounterStateMachine(snapshotPaddingBytes);
            counters.put(node, counter);
            return counter;
        };
        if (faults == null) {
            cluster = ClusterHarness.typedWithLearnersAndReads(temporary, nodes, voters, ELECTION,
                    List.of(GROUP), factory, new DefaultCommandCodec(),
                    new DefaultQueryCodec(), TypedWriteSettings.defaults(),
                    ReadSettings.defaults());
        } else {
            cluster = ClusterHarness.typedWithLearnersAndReadsAndTransport(
                    temporary, nodes, voters, ELECTION,
                    List.of(GROUP), factory, new DefaultCommandCodec(),
                    new DefaultQueryCodec(), TypedWriteSettings.defaults(),
                    ReadSettings.defaults(),
                    (node, aeron) -> new FaultTransportConfig(node, aeron, faults));
            for (int index = 0; index < nodes; index++) {
                faults.register(cluster.id(index), cluster.endpoint(index));
            }
        }
    }

    RaftClusterHarness(Path temporary, int voters, int snapshotPaddingBytes) {
        this(temporary, voters, snapshotPaddingBytes, null);
    }

    RaftClusterHarness(Path temporary, int voters, int snapshotPaddingBytes,
                       FaultNetwork faults) {
        this(temporary, voters, voters, snapshotPaddingBytes, faults);
    }

    void startCluster() {
        cluster.startAll();
    }

    void stopCluster() {
        if (!closed) {
            closed = true;
            if (client != null) {
                client.close();
                client = null;
            }
            cluster.close();
        }
    }

    void startNode(int node) {
        cluster.start(node);
    }

    void stopNode(int node) {
        cluster.stop(node);
    }

    void restartNode(int node) {
        stopNode(node);
        startNode(node);
    }

    int awaitLeader() {
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
        return cluster.leaderIndex(GROUP);
    }

    int awaitCommittedLeader() {
        return cluster.awaitCommittedLeader(GROUP, WAIT);
    }

    int leader() {
        return cluster.leaderIndex(GROUP);
    }

    List<Integer> followers() {
        List<Integer> result = new ArrayList<>();
        for (int node = 0; node < nodeCount(); node++) {
            if (cluster.server(node) != null && nodeView(node).role()
                    == io.hyperraft.consensus.leadership.ReplicaRole.FOLLOWER) {
                result.add(node);
            }
        }
        return List.copyOf(result);
    }

    int awaitNewLeader(int formerLeader) {
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0
                && cluster.leaderIndex(GROUP) != formerLeader, WAIT);
        return cluster.leaderIndex(GROUP);
    }

    ReplicaView nodeView(int node) {
        return cluster.server(node).view(GROUP);
    }

    HyperRaftServer server(int node) {
        return cluster.server(node);
    }

    NodeId nodeId(int node) {
        return cluster.id(node);
    }

    ApplyView applyView(int node) {
        return cluster.server(node).applyView(GROUP);
    }

    List<ReplicaView> groupView() {
        return cluster.activeViews(GROUP);
    }

    int nodeCount() {
        return cluster.size();
    }

    CounterStateMachine counter(int node) {
        return counters.get(cluster.id(node));
    }

    void connectClient(int bootstrap) {
        if (client != null) {
            client.close();
        }
        // Fault injection decorates only Peer delivery; the business RPC endpoint is Aeron.
        var topology = cluster.discovery().registry();
        var rpcProviders = topology.nodes().keySet().stream().collect(
                java.util.stream.Collectors.toMap(node -> node, node -> "aeron"));
        var rpcTopology = new io.hyperraft.discovery.Registry(
                topology.clusterNodes(), topology.nodes(), rpcProviders);
        client = HyperRaftClient.builder().clusterId(ClusterHarness.CLUSTER)
                .discovery(() -> rpcTopology)
                .transport(new AeronTransportConfig(cluster.aeronDirectory(),
                        2001, 2048, 2000, false))
                .bootstrapNodes(List.of(cluster.id(bootstrap))).build();
    }

    Long write(long amount) throws Exception {
        return writeAsync(amount, WAIT).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    LogEntry appendLocally(int node, long amount) throws Exception {
        byte[] payload = new DefaultCommandCodec().encode(new CounterStateMachine.Add(amount));
        return cluster.server(node).append(GROUP, payload).get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    void writeLocally(int node, long amount) throws Exception {
        LogEntry entry = appendLocally(node, amount);
        cluster.await(() -> applyView(node).appliedIndex() >= entry.index(), WAIT);
    }

    SnapshotDescriptor captureSnapshot(int node) throws Exception {
        return cluster.server(node).captureSnapshot(GROUP)
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    CompletableFuture<Long> writeAsync(long amount, Duration timeout) {
        return client.execute(GROUP, new CounterStateMachine.Add(amount), timeout)
                .toCompletableFuture();
    }

    long query() throws Exception {
        return client.query(GROUP, new CounterStateMachine.Value(),
                ReadConsistency.LINEARIZABLE).toCompletableFuture()
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    }

    void awaitConverged(long expectedValue, List<Long> expectedOrder) {
        cluster.await(() -> counters.size() == nodeCount()
                && counters.values().stream().allMatch(counter ->
                        counter.observedValue() == expectedValue
                                && counter.appliedAmounts().equals(expectedOrder)), WAIT);
    }

    void awaitCommitted(long index) {
        cluster.await(() -> !groupView().isEmpty() && groupView().stream()
                .allMatch(view -> view.commitIndex() >= index), WAIT);
    }

    void awaitApplied(long index) {
        cluster.await(() -> !groupView().isEmpty() && groupView().stream()
                .allMatch(view -> cluster.server(nodeIndex(view.nodeId()))
                        .applyView(GROUP).appliedIndex() >= index), WAIT);
    }

    private int nodeIndex(NodeId id) {
        for (int node = 0; node < nodeCount(); node++) {
            if (cluster.id(node).equals(id)) {
                return node;
            }
        }
        throw new IllegalArgumentException("unknown test node: " + id);
    }

    void await(Duration duration, java.util.function.BooleanSupplier condition) {
        cluster.await(condition, duration);
    }

    @Override
    public void close() {
        stopCluster();
    }
}
