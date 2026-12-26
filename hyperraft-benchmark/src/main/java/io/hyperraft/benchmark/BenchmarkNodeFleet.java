package io.hyperraft.benchmark;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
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

/**
 * Shared local Aeron node lifecycle for counter and account workloads.
 *
 * <p>Business factories supply a distinct machine per replica; topology, disk,
 * election policy and resource settings remain identical across workloads.
 */
public final class BenchmarkNodeFleet implements AutoCloseable {
    public static final ClusterId CLUSTER = BenchmarkCluster.CLUSTER;
    private final BenchmarkReplicationPolicy replication;
    private final TypedWriteSettings settings;
    private final Path root;
    private final MediaDriver driver;
    private final List<NodeId> nodeIds = new ArrayList<>();
    private final List<GroupId> groupIds = new ArrayList<>();
    private final List<HyperRaftServer> servers = new ArrayList<>();
    private final HyperRaftDiscovery discovery;
    private final AeronTransportConfig transport;
    private final java.util.function.BiFunction<NodeId, GroupId, StateMachine> machines;
    private final io.hyperraft.transport.codec.CommandCodec codec;

    public BenchmarkNodeFleet(Path root, int nodeCount, int groupCount, int stripes,
            java.util.function.BiFunction<NodeId, GroupId, StateMachine> factory,
            io.hyperraft.transport.codec.CommandCodec codec) {
        this.machines = java.util.Objects.requireNonNull(factory, "factory");
        this.codec = java.util.Objects.requireNonNull(codec, "codec");
        if ((nodeCount != 3 && nodeCount != 5) || groupCount < 1 || groupCount > 500 || stripes < 1) {
            throw new IllegalArgumentException("invalid topology");
        }
        this.root = root;
        replication = BenchmarkReplicationPolicy.configured();
        settings = new TypedWriteSettings(stripes, 64, 256, Duration.ofSeconds(30),
                new io.hyperraft.runtime.config.AppendSettings(4096, 64L * 1024 * 1024,
                        replication.appendEntries(), BenchmarkReplicationPolicy.APPEND_BYTES,
                        Duration.ofNanos(Long.getLong("benchmark.append.waitNanos", 0L))));

        try (var listeners = new BenchmarkListeners()) {
            Map<NodeId, Node> nodes = new LinkedHashMap<>();
            Map<NodeId, String> providers = new HashMap<>();
            Set<NodeId> members = new HashSet<>();
            for (int i = 0; i < nodeCount; i++) {
                NodeId id = new NodeId("node-" + (i + 1));
                nodeIds.add(id);
                nodes.put(id, new Node(id, listeners.reserve(id)));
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
            try {
                startServers(nodes, members, listeners);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }
    }

    /**
     * Hands each reserved listener to Aeron immediately before the corresponding start.
     */
    private void startServers(Map<NodeId, Node> nodes, Set<NodeId> members, BenchmarkListeners listeners) {
        Map<GroupId, GroupMembership> groups = new LinkedHashMap<>();
        for (GroupId id : groupIds) {
            groups.put(id, GroupMembership.bootstrap(GroupMembershipConfig.voters(members)));
        }
        for (NodeId id : nodeIds) {
            Map<GroupId, StateMachine> replicas = new LinkedHashMap<>();
            for (GroupId group : groupIds) {
                replicas.put(group, machines.apply(id, group));
            }
            Duration electionMin = groupIds.size() >= 100
                    ? Duration.ofSeconds(30) : Duration.ofSeconds(3);
            Duration electionMax = groupIds.size() >= 100
                    ? Duration.ofSeconds(60) : Duration.ofSeconds(6);
            ServerConfig config = new ServerConfig(CLUSTER, nodes.get(id), groups,
                    discovery, new ElectionConfig(electionMin, electionMax,
                    Duration.ofMillis(100)), transport,
                    new StorageConfig(root.resolve("storage")),
                    Boolean.getBoolean("benchmark.observe")
                            ? new io.hyperraft.observability.ObservationSettings(true,
                                    new java.net.InetSocketAddress("127.0.0.1", 0), false)
                            : io.hyperraft.observability.ObservationSettings.disabled());
            int window = replication.requests();
            if (window != 1) {
                config = config.withReplication(new io.hyperraft.runtime.config.ReplicationWindowSettings(
                        window, window * BenchmarkReplicationPolicy.APPEND_BYTES));
            }
            HyperRaftServer server = HyperRaftServer.createTyped(config, replicas, codec, settings);
            servers.add(server);
            listeners.release(id);
            server.start();
        }
    }

    public List<HyperRaftServer> servers() {
        return List.copyOf(servers);
    }

    /**
     * Reads every running server's replication settings before measurement.
     * Older single-window runtime jars lack the replication accessor.
     */
    Map<String, Object> nativeSettings() {
        List<Map<String, Object>> policies = servers.stream().map(server -> {
            try {
                var actual = server.config().replication();
                return replication.hyperraft(actual.maxRequests(), actual.maxBytes());
            } catch (NoSuchMethodError historicalRuntime) {
                if (replication.requests() != 1) {
                    throw historicalRuntime;
                }
                return Map.<String, Object>of("mode", replication.alignment().name(),
                        "nativeConfiguredWindow", "UNKNOWN", "sourceDerivedDataWindow", "UNKNOWN",
                        "requestedEffectiveWindow", "UNKNOWN", "nativeInflightByteBudget", "UNKNOWN",
                        "observedDataWindow", "NOT_MEASURED_IN_CASE");
            }
        }).toList();
        var appends = settings.appends();
        var settingsSnapshot = new LinkedHashMap<String, Object>();
        settingsSnapshot.put("replicationWindowRequested", replication.requests());
        settingsSnapshot.put("replicationPolicy", policies);
        settingsSnapshot.put("appendEntries", appends.maxEntries());
        settingsSnapshot.put("appendBytes", appends.maxBytes());
        settingsSnapshot.put("batchWaitNanos", appends.maxWait().toNanos());
        settingsSnapshot.put("applyStripesPerNode", settings.stateStripes());
        for (String option : List.of("journalV2", "writePipeline", "orderedWrites",
                "adaptiveAck", "efficientDispatch", "followerCoalescing", "batchPolicy",
                "multiReserve", "commitSharing", "replicaIdle", "applyWakeup",
                "applyBatchRead", "peerFanout", "pairedAcks",
                "compactEncoding", "leanPolling", "commitCarry", "pacedOffers")) {
            settingsSnapshot.put(option, Boolean.getBoolean("hyperraft.experimental." + option));
        }
        return Map.copyOf(settingsSnapshot);
    }

    public List<NodeId> nodes() {
        return List.copyOf(nodeIds);
    }

    public List<GroupId> groups() {
        return List.copyOf(groupIds);
    }

    public HyperRaftDiscovery discovery() {
        return discovery;
    }

    public AeronTransportConfig transport() {
        return transport;
    }

    /**
     * Restarts one process-equivalent server lifetime against its existing files.
     * This is an orderly node restart, not a machine power-loss simulation.
     */
    public HyperRaftServer restart(NodeId node) {
        int index = nodeIds.indexOf(node);
        if (index < 0) {
            throw new IllegalArgumentException("node");
        }
        var previous = servers.get(index);
        var config = previous.config();
        previous.close();
        var restored = new LinkedHashMap<GroupId, StateMachine>();
        groupIds.forEach(group -> restored.put(group, machines.apply(node, group)));
        var replacement = HyperRaftServer.createTyped(config, restored, codec, settings);
        servers.set(index, replacement);
        replacement.start();
        return replacement;
    }

    @Override
    public void close() {
        for (HyperRaftServer server : servers) {
            server.close();
        }
        driver.close();
        // Iteration data is transient; reports are stored outside this root.
        try (var files = Files.walk(root)) {
            files.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Temporary files may remain after a failed native close.
                }
            });
        } catch (IOException ignored) {
            // Cleanup does not turn a completed validation into a storage claim.
        }
    }

}
