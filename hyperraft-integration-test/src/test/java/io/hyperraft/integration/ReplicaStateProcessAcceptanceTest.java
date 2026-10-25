package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminStatus;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.CleanupMode;

/**
 * Reads production Admin state from four independent JVMs using real UDP and files.
 *
 * <p>A shared test MediaDriver is infrastructure, not an in-process Raft
 * simulation. The learner process is killed and restarted on its original
 * directory; the test observes a new instance and retained applied history.
 */
class ReplicaStateProcessAcceptanceTest {
    private static final ClusterId CLUSTER = new ClusterId("state-processes");
    private static final GroupId GROUP = new GroupId("state-group");
    @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path temporary;

    @Test
    void killedLeaderRecoversAcknowledgedBusinessHistoryAfterSuccessorWrites() throws Exception {
        var processes = new ArrayList<Process>();
        CounterHistory history = new CounterHistory();
        String directory = temporary.resolve("aeron").toString();
        try (var ports = new ReservedEndpoints();
             var driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                     .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                     .dirDeleteOnShutdown(true))) {
            List<Integer> nodePorts = new ArrayList<>();
            for (int index = 1; index <= 4; index++) {
                nodePorts.add(ports.reserve(new NodeId("n" + index)));
            }
            String encodedPorts = nodePorts.stream().map(Object::toString)
                    .collect(java.util.stream.Collectors.joining(","));
            for (int index = 1; index <= 4; index++) {
                ports.release(new NodeId("n" + index));
                processes.add(startNode(index, directory, encodedPorts));
            }
            NodeId control = new NodeId("control");
            Endpoint reply = new Endpoint("127.0.0.1", ports.reserve(control));
            ports.release(control);
            try (var admin = new ControlClient(CLUSTER, registry(encodedPorts),
                    transport(directory), reply, 32)) {
                var samples = awaitSamples(admin, null, 0);
                String leader = samples.values().stream()
                        .filter(sample -> sample.role() == AdminReplicaState.Role.LEADER)
                        .findFirst().orElseThrow().nodeId();
                try (var client = businessClient(encodedPorts, directory, leader)) {
                    recordWrite(client, history, 2);
                    recordWrite(client, history, 3);
                    recordRead(client, history);
                }
                int killed = Integer.parseInt(leader.substring(1)) - 1;
                Process formerLeader = processes.get(killed);
                formerLeader.destroyForcibly();
                assertTrue(formerLeader.waitFor(10, TimeUnit.SECONDS));
                assertNotEquals(0, formerLeader.exitValue());
                String successor = awaitSuccessor(admin, leader);
                try (var client = businessClient(encodedPorts, directory, successor)) {
                    assertEquals(5, recordRead(client, history));
                    assertEquals(12, recordWrite(client, history, 7));
                    var response = admin.request(new NodeId(successor), GROUP,
                            new AdminCommand.ObserveReplicaState(null), Duration.ofSeconds(2))
                            .get(3, TimeUnit.SECONDS);
                    long committed = assertInstanceOf(AdminReplicaState.class, response.payload())
                            .replication().commitIndex();
                    processes.set(killed, startNode(killed + 1, directory, encodedPorts));
                    awaitSamples(admin, null, committed);
                    try (var recovered = businessClient(encodedPorts, directory, leader)) {
                        assertEquals(12, awaitLocalValue(recovered, 12));
                    }
                    assertEquals(12, recordRead(client, history));
                }
                assertTrue(history.linearizable(), () -> history.operations().toString());
                System.out.println("kill9 business history: leader=" + leader + ", successor="
                        + successor + ", exit=" + formerLeader.exitValue() + ", history="
                        + history.operations());
            }
        } finally {
            for (Process process : processes) {
                if (process.isAlive()) {
                    process.destroyForcibly();
                    assertTrue(process.waitFor(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    private static HyperRaftClient businessClient(String ports, String directory, String leader) {
        return HyperRaftClient.builder().clusterId(CLUSTER).discovery(() -> registry(ports))
                .transport(transport(directory)).bootstrapNodes(List.of(new NodeId(leader))).build();
    }

    private static long recordWrite(HyperRaftClient client, CounterHistory history, long amount)
            throws Exception {
        long invoked = history.invoke();
        long result = client.execute(GROUP, new CounterStateMachine.Add(amount))
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
        history.complete(invoked, true, amount, result);
        return result;
    }

    private static long recordRead(HyperRaftClient client, CounterHistory history) throws Exception {
        long invoked = history.invoke();
        long result = client.query(GROUP, new CounterStateMachine.Value())
                .toCompletableFuture().get(10, TimeUnit.SECONDS);
        history.complete(invoked, false, 0, result);
        return result;
    }

    private static long awaitLocalValue(HyperRaftClient client, long expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        long value;
        do {
            // Admin progress is a throttled sample, and LOCAL explicitly permits stale reads.
            value = client.query(GROUP, new CounterStateMachine.Value(),
                    io.hyperraft.core.query.ReadConsistency.LOCAL)
                    .toCompletableFuture().get(5, TimeUnit.SECONDS);
            if (value == expected) {
                return value;
            }
            Thread.sleep(25);
        } while (System.nanoTime() < deadline);
        return value;
    }

    private static String awaitSuccessor(ControlClient client, String former) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            for (int index = 1; index <= 3; index++) {
                String node = "n" + index;
                if (node.equals(former)) {
                    continue;
                }
                var response = client.request(new NodeId(node), GROUP,
                        new AdminCommand.ObserveReplicaState(null), Duration.ofSeconds(2))
                        .get(3, TimeUnit.SECONDS);
                if (response.payload() instanceof AdminReplicaState state
                        && state.role() == AdminReplicaState.Role.LEADER) {
                    return node;
                }
            }
            Thread.sleep(25);
        }
        throw new AssertionError("surviving majority did not elect a successor");
    }

    @Test
    void reportsThreeVotersAndLearnerAcrossProcessRestart() throws Exception {
        var processes = new ArrayList<Process>();
        String directory = temporary.resolve("aeron").toString();
        try (var ports = new ReservedEndpoints();
             var driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                     .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                     .dirDeleteOnShutdown(true))) {
            List<Integer> nodePorts = new ArrayList<>();
            for (int index = 1; index <= 4; index++) {
                nodePorts.add(ports.reserve(new NodeId("n" + index)));
            }
            String encodedPorts = nodePorts.stream().map(Object::toString)
                    .collect(java.util.stream.Collectors.joining(","));
            for (int index = 1; index <= 4; index++) {
                ports.release(new NodeId("n" + index));
                processes.add(startNode(index, directory, encodedPorts));
            }
            NodeId control = new NodeId("control");
            Endpoint reply = new Endpoint("127.0.0.1", ports.reserve(control));
            ports.release(control);
            try (var client = new ControlClient(CLUSTER, registry(encodedPorts),
                    transport(directory), reply, 32)) {
                var initial = awaitSamples(client, null, 0);
                assertEquals(1, initial.values().stream()
                        .filter(sample -> sample.role() == AdminReplicaState.Role.LEADER).count());
                assertEquals(AdminReplicaState.Role.LEARNER, initial.get("n4").role());
                UUID oldInstance = initial.get("n4").incarnation();
                String leader = initial.values().stream()
                        .filter(sample -> sample.role() == AdminReplicaState.Role.LEADER)
                        .findFirst().orElseThrow().nodeId();
                var leaderProcess = processes.get(Integer.parseInt(leader.substring(1)) - 1);
                leaderProcess.getOutputStream().write("append\n".getBytes(StandardCharsets.UTF_8));
                leaderProcess.getOutputStream().flush();
                long baseline = initial.get(leader).replication().commitIndex();
                var replicated = awaitSamples(client, null, baseline + 1);
                long applied = replicated.get("n4").apply().appliedIndex();
                assertTrue(applied >= baseline + 1);
                Process learner = processes.get(3);
                learner.destroyForcibly();
                assertTrue(learner.waitFor(10, TimeUnit.SECONDS));
                assertThrows(Exception.class, () -> client.request(new NodeId("n4"), GROUP,
                        new AdminCommand.ObserveReplicaState(null), Duration.ofMillis(500))
                        .get(2, TimeUnit.SECONDS));
                processes.set(3, startNode(4, directory, encodedPorts));
                var recovered = awaitSamples(client, oldInstance, applied);
                assertEquals(AdminReplicaState.Role.LEARNER, recovered.get("n4").role());
                assertNotEquals(oldInstance, recovered.get("n4").incarnation());
                assertEquals(AdminReplicaState.Durability.SYNC_CONFIRMED,
                        recovered.get("n4").replication().durability());
            }
        } finally {
            for (Process process : processes) {
                process.destroy();
            }
            for (Process process : processes) {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    assertTrue(process.waitFor(5, TimeUnit.SECONDS));
                }
            }
        }
    }

    private Process startNode(int index, String directory, String ports) throws Exception {
        var command = List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED",
                "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED",
                "-cp", System.getProperty("hyperraft.test.classpath", System.getProperty("java.class.path")),
                NodeMain.class.getName(), temporary.resolve("storage").toString(),
                directory, ports, Integer.toString(index));
        return new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(
                        temporary.resolve("node-" + index + ".log").toFile())).start();
    }

    private static Map<String, AdminReplicaState> awaitSamples(
            ControlClient client, UUID excludedLearner, long applied) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        Map<String, AdminReplicaState> samples = new HashMap<>();
        Map<String, String> unavailableNodes = new HashMap<>();
        while (System.nanoTime() < deadline) {
            samples.clear();
            unavailableNodes.clear();
            for (int index = 1; index <= 4; index++) {
                try {
                    var response = client.request(new NodeId("n" + index), GROUP,
                            new AdminCommand.ObserveReplicaState(null), Duration.ofMillis(500))
                            .get(1, TimeUnit.SECONDS);
                    if (response.status() == AdminStatus.SUCCESS
                            && response.payload() instanceof AdminReplicaState state) {
                        samples.put(state.nodeId(), state);
                    } else {
                        unavailableNodes.put("n" + index, response.toString());
                    }
                } catch (Exception unavailable) {
                    unavailableNodes.put("n" + index, unavailable.toString());
                }
            }
            var learner = samples.get("n4");
            if (samples.size() == 4 && learner != null && learner.apply() != null
                    && learner.apply().appliedIndex() >= applied
                    && samples.values().stream().allMatch(sample -> sample.apply() != null
                            && sample.apply().appliedIndex() >= applied)
                    && !learner.incarnation().equals(excludedLearner)
                    && samples.values().stream().filter(sample ->
                    sample.role() == AdminReplicaState.Role.LEADER).count() == 1) {
                return Map.copyOf(samples);
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Replica process observations did not converge: " + samples
                + "; unavailable=" + unavailableNodes);
    }

    private static AeronTransportConfig transport(String directory) {
        return new AeronTransportConfig(directory, 2001, 2048, 2000, false);
    }

    private static Registry registry(String ports) {
        String[] values = ports.split(",");
        Map<NodeId, Node> nodes = new HashMap<>();
        Map<NodeId, String> providers = new HashMap<>();
        for (int index = 0; index < values.length; index++) {
            NodeId id = new NodeId("n" + (index + 1));
            nodes.put(id, new Node(id, new Endpoint("127.0.0.1", Integer.parseInt(values[index]))));
            providers.put(id, "aeron");
        }
        return new Registry(Map.of(CLUSTER, nodes.keySet()), nodes, providers);
    }

    /**
     * Isolated Node entry point; stdin controls fixture lifetime and one append.
     */
    public static final class NodeMain {
        public static void main(String[] args) throws Exception {
            Registry registry = registry(args[2]);
            NodeId local = new NodeId("n" + args[3]);
            Set<NodeId> voters = Set.of(new NodeId("n1"), new NodeId("n2"), new NodeId("n3"));
            Set<NodeId> learners = Set.of(new NodeId("n4"));
            var config = new ServerConfig(CLUSTER, registry.nodes().get(local),
                    Map.of(GROUP, GroupMembership.bootstrap(new GroupMembershipConfig(voters, learners))), () -> registry,
                    new ElectionConfig(Duration.ofMillis(600), Duration.ofMillis(1200),
                            Duration.ofMillis(100)), transport(args[1]), new StorageConfig(Path.of(args[0])));
            try (var server = HyperRaftServer.createTyped(config, Map.of(GROUP, new CounterStateMachine()));
                 var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                server.start();
                String line;
                while ((line = input.readLine()) != null && !line.equals("stop")) {
                    if (line.equals("append")) {
                        byte[] command = new io.hyperraft.transport.codec.DefaultCommandCodec()
                                .encode(new CounterStateMachine.Add(1));
                        server.replicas().get(GROUP).append(command).get(5, TimeUnit.SECONDS);
                    }
                }
            }
        }
    }
}
