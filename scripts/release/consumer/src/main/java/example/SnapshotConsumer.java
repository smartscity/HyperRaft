package example;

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
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.spring.boot.HyperRaftAutoConfiguration;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.net.BindException;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * External artifact-consumption smoke test, using only published public APIs.
 *
 * <p>Runs three embedded servers over real UDP/Aeron. This is bounded integration
 * coverage in one JVM, not a multi-host deployment or a performance benchmark.
 */
public final class SnapshotConsumer {
    private static final GroupId GROUP = new GroupId("snapshot-consumer");
    private static final ClusterId CLUSTER = new ClusterId("snapshot-consumer");

    public static void main(String[] args) throws Exception {
        verifyPublishedClasses();
        Path directory = Files.createTempDirectory("hyperraft-consumer-");
        List<DatagramSocket> reservations = new ArrayList<>();
        List<HyperRaftServer> servers = new ArrayList<>();
        List<Counter> counters = new ArrayList<>();
        try {
            Map<NodeId, Node> nodes = new LinkedHashMap<>();
            for (int index = 0; index < 3; index++) {
                DatagramSocket reservation = reserve(index);
                reservations.add(reservation);
                NodeId id = new NodeId("consumer-" + index);
                nodes.put(id, new Node(id, new Endpoint("127.0.0.1", reservation.getLocalPort())));
            }
            Map<NodeId, String> providers = nodes.keySet().stream().collect(Collectors.toMap(id -> id, id -> "aeron"));
            Registry registry = new Registry(Map.of(CLUSTER, Set.copyOf(nodes.keySet())), nodes, providers);
            HyperRaftDiscovery discovery = () -> registry;
            GroupMembership membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(nodes.keySet()));
            int index = 0;
            for (Node node : nodes.values()) {
                Counter counter = new Counter();
                counters.add(counter);
                ServerConfig config = new ServerConfig(CLUSTER, node, GROUP, membership, discovery,
                        new ElectionConfig(Duration.ofMillis(600), Duration.ofMillis(1200), Duration.ofMillis(100)),
                        new AeronTransportConfig(directory.resolve("aeron-" + index).toString(), 2001, 2048, 2000, true),
                        new StorageConfig(directory.resolve("storage-" + index)));
                reservations.get(index).close();
                HyperRaftServer server = HyperRaftServer.createTyped(config, Map.of(GROUP, counter));
                servers.add(server);
                server.start();
                index++;
            }
            await(() -> servers.stream().filter(server -> server.view(GROUP).role() == ReplicaRole.LEADER).count() == 1);
            NodeId leader = servers.stream().filter(server -> server.view(GROUP).role() == ReplicaRole.LEADER).findFirst().orElseThrow().config().node().nodeId();
            try (HyperRaftClient client = HyperRaftClient.builder().clusterId(CLUSTER).discovery(discovery)
                    .transport(new AeronTransportConfig(directory.resolve("client-aeron").toString(), 2001, 2048, 2000, true))
                    .bootstrapNodes(List.of(leader)).build()) {
                Long written = client.execute(GROUP, new Add(42)).toCompletableFuture().get(30, TimeUnit.SECONDS);
                if (written != 42) {
                    throw new AssertionError("Unexpected write result: " + written);
                }
                Long read = client.query(GROUP, new Read()).toCompletableFuture().get(30, TimeUnit.SECONDS);
                if (read != 42) {
                    throw new AssertionError("Unexpected read result: " + read);
                }
                await(() -> counters.stream().allMatch(counter -> counter.value == 42));
            }
        } finally {
            closeResources(servers, reservations, directory);
        }
        System.out.println("SNAPSHOT_CONSUMER_PASS: replicas=3, write=42, linearizableRead=42, allReplicas=42, shutdown=PASS");
    }

    /**
     * Attempts every shutdown and cleanup operation even after a prior failure.
     */
    private static void closeResources(List<HyperRaftServer> servers, List<DatagramSocket> reservations,
                                       Path directory) throws Exception {
        Exception failure = null;
        for (int index = servers.size() - 1; index >= 0; index--) {
            try {
                servers.get(index).close();
            } catch (Exception error) {
                if (failure == null) {
                    failure = error;
                } else {
                    failure.addSuppressed(error);
                }
            }
        }
        for (DatagramSocket socket : reservations) {
            socket.close();
        }
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (Exception error) {
            if (failure == null) {
                failure = error;
            } else {
                failure.addSuppressed(error);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * Checks JAR loading and Spring's conditional configuration without starting
     * an unconfigured fourth server.
     */
    private static void verifyPublishedClasses() throws Exception {
        for (Class<?> type : List.of(HyperRaftClient.class, HyperRaftServer.class, HyperRaftAutoConfiguration.class)) {
            String source = type.getProtectionDomain().getCodeSource().getLocation().toString();
            if (!source.endsWith(".jar") || !source.contains("SNAPSHOT")) {
                throw new AssertionError("Not a SNAPSHOT JAR: " + source);
            }
            System.out.println("CONSUMER_CLASS " + type.getName() + " " + source);
        }
        try (var input = HyperRaftAutoConfiguration.class.getResourceAsStream("/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
            if (input == null || !new String(input.readAllBytes(), StandardCharsets.UTF_8).contains(HyperRaftAutoConfiguration.class.getName())) {
                throw new AssertionError("Missing Spring auto-configuration metadata");
            }
        }
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(HyperRaftAutoConfiguration.class);
            context.refresh();
            if (!context.getBeansOfType(HyperRaftServer.class).isEmpty()) {
                throw new AssertionError("Unconfigured server unexpectedly started");
            }
        }
    }

    /**
     * Reserves listeners below the ephemeral UDP range until each server binds.
     */
    private static DatagramSocket reserve(int index) throws Exception {
        for (int port = 24000 + index * 1000; port < 25000 + index * 1000; port++) {
            try {
                return new DatagramSocket(port);
            } catch (BindException occupied) {
                // Try the next bounded candidate without disturbing existing listeners.
            }
        }
        throw new IllegalStateException("No available consumer listener");
    }

    /**
     * Bounds election and asynchronous replication waits to thirty seconds.
     */
    private static void await(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Consumer condition timed out");
            }
            Thread.sleep(20);
        }
    }

    /**
     * Adds one replicated value through the public business codec.
     */
    public record Add(long delta) implements Command<Long> {
    }

    /**
     * Reads the replicated counter through the default linearizable query path.
     */
    public record Read() implements Query<Long> {
    }

    /**
     * Owns the deterministic counter; volatile visibility is solely for the smoke observer.
     */
    private static final class Counter implements StateMachine {
        private volatile long value;

        @Override
        @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            if (!(command instanceof Add add)) {
                throw new IllegalArgumentException("Unexpected command");
            }
            value += add.delta();
            return (R) Long.valueOf(value);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <R> R query(Query<R> query) {
            if (!(query instanceof Read)) {
                throw new IllegalArgumentException("Unexpected query");
            }
            return (R) Long.valueOf(value);
        }
    }
}
