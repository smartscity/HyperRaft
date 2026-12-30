package io.hyperraft.benchmark;

import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;

import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Owns one HyperRaft voter with its own embedded Aeron driver and log directory.
 */
final class HyperRaftProcessVoter extends ProcessVoter {
    private final AccountStateMachine machine;
    private final AccountPayloadCodec codec;
    private final HyperRaftServer server;
    private final TypedWriteSettings writes;
    private HyperRaftNormalLane lane;

    HyperRaftProcessVoter(Path root, ProcessTopology topology, int payload) {
        var policy = BenchmarkReplicationPolicy.configured();
        writes = new TypedWriteSettings(2, 64, 256, Duration.ofSeconds(30),
                new AppendSettings(4096, 64L * 1024 * 1024, policy.appendEntries(),
                        BenchmarkReplicationPolicy.APPEND_BYTES, Duration.ZERO));
        var config = config(root, topology, policy.requests());
        machine = new AccountStateMachine(MatrixAccountFleet.BALANCE, "node-" + (topology.local() + 1));
        codec = new AccountPayloadCodec(payload);
        server = HyperRaftServer.createTyped(config, Map.of(GROUP, machine), codec, writes);
        try {
            server.start();
        } catch (RuntimeException failure) {
            try {
                server.close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * All participants see the same membership but open only their own endpoint.
     */
    private static ServerConfig config(Path root, ProcessTopology topology, int window) {
        var nodes = new LinkedHashMap<NodeId, Node>();
        var providers = new LinkedHashMap<NodeId, String>();
        for (int i = 0; i < topology.ports().size(); i++) {
            var id = new NodeId("node-" + (i + 1));
            nodes.put(id, new Node(id, new Endpoint(ProcessTopology.HOST, topology.ports().get(i))));
            providers.put(id, "aeron");
        }
        var cluster = BenchmarkNodeFleet.CLUSTER;
        var members = Set.copyOf(nodes.keySet());
        var registry = new Registry(Map.of(cluster, members), nodes, providers);
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(members));
        var local = nodes.get(new NodeId("node-" + (topology.local() + 1)));
        var transport = new AeronTransportConfig(root.resolve("aeron").toString(), 2001, 2048, 2000, true);
        return new ServerConfig(cluster, local, Map.of(GROUP, membership), () -> registry,
                new ElectionConfig(Duration.ofSeconds(3), Duration.ofSeconds(6), Duration.ofMillis(100)),
                transport, new StorageConfig(root.resolve("storage")),
                io.hyperraft.observability.ObservationSettings.disabled())
                .withReplication(new ReplicationWindowSettings(window, window * BenchmarkReplicationPolicy.APPEND_BYTES));
    }

    @Override
    long leaderTerm() {
        var view = server.view(GROUP);
        return view.running() && view.role() == ReplicaRole.LEADER ? view.currentTerm() : 0;
    }

    @Override
    long committed() {
        return server.view(GROUP).commitIndex();
    }

    @Override
    long applied() {
        return server.applyView(GROUP).appliedIndex();
    }

    @Override
    AccountStateMachine machine() {
        return machine;
    }

    @Override
    Map<String, Object> settings() {
        var actual = server.config().replication();
        return Map.of("replicationPolicy", BenchmarkReplicationPolicy.configured()
                        .hyperraft(actual.maxRequests(), actual.maxBytes()),
                "maxEntriesSize", writes.appends().maxEntries(),
                "batchWaitNanos", writes.appends().maxWait().toNanos(),
                "journalV2", Boolean.getBoolean("hyperraft.experimental.journalV2"));
    }

    @Override
    CompletableFuture<Long> barrier() {
        return server.replica(GROUP).readIndex(System.nanoTime() + Duration.ofSeconds(20).toNanos());
    }

    @Override
    void openLane() {
        lane = new HyperRaftNormalLane(GROUP, server, machine, codec);
    }

    @Override
    public CompletableFuture<Result> submit(GroupId group, Request request, Duration timeout) {
        return lane.submit(request, timeout);
    }

    @Override
    public boolean poll() {
        return lane.poll();
    }

    @Override
    public void close() {
        try {
            if (lane != null) {
                lane.close();
            }
        } finally {
            server.close();
        }
    }
}
