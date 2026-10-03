package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.rebalance.RebalanceExecutionPolicy;
import io.hyperraft.control.rebalance.RebalanceExecutor;
import io.hyperraft.control.rebalance.RebalanceClientAdministration;
import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives the actual Rebalance Executor over real Aeron Replicas.
 *
 * <p>The production administration adapter routes requests through the
 * shared Client Aeron endpoint to actual Servers.
 */
final class RebalanceAeronAcceptanceTest {
    private static final GroupId GROUP = new GroupId("rebalance-aeron");
    private static final GroupId OTHER = new GroupId("rebalance-hosting-other");
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));

    @TempDir Path temporary;

    @Test
    void newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup() throws Exception {
        Map<NodeId, Map<GroupId, CounterStateMachine>> machines = new ConcurrentHashMap<>();
        try (ClusterHarness cluster = ClusterHarness.typedWithLearnersAndHosting(
                temporary, 6, 3, ELECTION, List.of(GROUP, OTHER),
                (node, group) -> {
                    CounterStateMachine machine = new CounterStateMachine();
                    machines.computeIfAbsent(node, ignored -> new ConcurrentHashMap<>())
                            .put(group, machine);
                    return machine;
                }, (node, group) -> !node.equals(new NodeId("node-6"))
                        || group.equals(OTHER))) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0,
                    Duration.ofSeconds(20));
            int leader = cluster.leaderIndex(GROUP);
            cluster.server(leader).addLearner(GROUP, cluster.id(3))
                    .get(20, TimeUnit.SECONDS);
            cluster.server(leader).addLearner(GROUP, cluster.id(4))
                    .get(20, TimeUnit.SECONDS);
            byte[] command = new DefaultCommandCodec().encode(new CounterStateMachine.Add(7));
            var entry = cluster.server(leader).append(GROUP, command)
                    .get(10, TimeUnit.SECONDS);
            cluster.await(() -> cluster.server(leader).applyView(GROUP).appliedIndex()
                    >= entry.index(), Duration.ofSeconds(20));
            cluster.server(leader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);

            Set<NodeId> retained = new HashSet<>(Set.of(
                    cluster.id(0), cluster.id(1), cluster.id(2)));
            retained.remove(cluster.id(leader));
            retained.add(cluster.id(5));
            GroupPlacementTarget target = new GroupPlacementTarget(GROUP,
                    retained,
                    Set.of(cluster.id(3), cluster.id(4)));
            RebalanceExecutionPolicy policy = new RebalanceExecutionPolicy(1, 1,
                    Duration.ofMillis(10), Duration.ofSeconds(10),
                    Duration.ofSeconds(20), Duration.ofSeconds(10),
                    Duration.ofSeconds(30));
            try (ReservedEndpoints endpoints = new ReservedEndpoints()) {
                NodeId controlId = new NodeId("rebalance-control-client");
                Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(controlId));
                endpoints.release(controlId);
                try (ControlClient control = new ControlClient(ClusterHarness.CLUSTER,
                        cluster.discovery().registry(), new AeronTransportConfig(
                                cluster.aeronDirectory(), 2001, 2048, 2000, false),
                        reply, 256);
                     RebalanceExecutor executor = new RebalanceExecutor(
                             new RebalanceClientAdministration(control,
                                     Duration.ofSeconds(10)), policy)) {
                RebalanceObservation finalState;
                try {
                    finalState = executor.submit(target).get(60, TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException failure) {
                    throw new AssertionError("Rebalance status: " + executor.statuses(), failure);
                }
                assertEquals(target.voters(),
                        finalState.membership().configuration().voters());
                assertEquals(target.learners(),
                        finalState.membership().configuration().learners());
                assertEquals(target.nodes(), finalState.hostedNodes());
                assertFalse(cluster.server(leader).replicas().containsKey(GROUP));
                assertTrue(cluster.server(5).replicas().containsKey(GROUP));
                assertEquals(7, machines.get(cluster.id(5)).get(GROUP).observedValue());
                for (int index = 0; index < cluster.size(); index++) {
                    assertTrue(cluster.server(index).replicas().containsKey(OTHER));
                }
                cluster.stop(leader);
                cluster.start(leader);
                assertFalse(cluster.server(leader).replicas().containsKey(GROUP));
                assertTrue(cluster.server(leader).replicas().containsKey(OTHER));
                }
            }
        }
    }

    @Test
    void unavailableTargetBlocksWithoutRemovingVoterThenResumesAfterRestart()
            throws Exception {
        unavailableNodeBlocksWithoutRemovalThenResumes(5);
    }

    @Test
    void unavailableSourceBlocksCleanupThenResumesAfterRestart()
            throws Exception {
        unavailableNodeBlocksWithoutRemovalThenResumes(2);
    }

    private void unavailableNodeBlocksWithoutRemovalThenResumes(int unavailableIndex)
            throws Exception {
        try (ClusterHarness cluster = ClusterHarness.typedWithLearnersAndHosting(
                temporary, 6, 3, ELECTION, List.of(GROUP, OTHER),
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6"))
                        || group.equals(OTHER))) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0,
                    Duration.ofSeconds(20));
            int leader = cluster.leaderIndex(GROUP);
            cluster.server(leader).addLearner(GROUP, cluster.id(3))
                    .get(20, TimeUnit.SECONDS);
            cluster.server(leader).addLearner(GROUP, cluster.id(4))
                    .get(20, TimeUnit.SECONDS);
            cluster.stop(unavailableIndex);

            GroupPlacementTarget target = new GroupPlacementTarget(GROUP,
                    Set.of(cluster.id(0), cluster.id(1), cluster.id(5)),
                    Set.of(cluster.id(3), cluster.id(4)));
            try (ReservedEndpoints endpoints = new ReservedEndpoints()) {
                NodeId controlId = new NodeId("rebalance-failure-control");
                Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(controlId));
                endpoints.release(controlId);
                try (ControlClient control = new ControlClient(ClusterHarness.CLUSTER,
                        cluster.discovery().registry(), new AeronTransportConfig(
                                cluster.aeronDirectory(), 2001, 2048, 2000, false),
                        reply, 64);
                     RebalanceExecutor executor = new RebalanceExecutor(
                             new RebalanceClientAdministration(control,
                                     Duration.ofMillis(400)),
                             new RebalanceExecutionPolicy(1, 1,
                                     Duration.ofMillis(20), Duration.ofSeconds(5),
                                     Duration.ofSeconds(20), Duration.ofSeconds(3),
                                     Duration.ofSeconds(2)))) {
                    ExecutionException blocked = assertThrows(ExecutionException.class,
                            () -> executor.submit(target).get(15, TimeUnit.SECONDS));
                    assertEquals(io.hyperraft.control.rebalance.RebalanceFailure.Reason.TIMEOUT,
                            ((io.hyperraft.control.rebalance.RebalanceFailure)
                                    blocked.getCause()).reason());
                    cluster.await(() -> cluster.leaderIndex(GROUP) >= 0,
                            Duration.ofSeconds(20));
                    assertEquals(Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                            cluster.server(cluster.leaderIndex(GROUP))
                                    .queryMembership(GROUP).configuration().voters());
                    if (unavailableIndex != 2) {
                        assertTrue(cluster.server(2).replicas().containsKey(GROUP));
                    }

                    cluster.start(unavailableIndex);
                    RebalanceObservation converged = executor.submit(target)
                            .get(90, TimeUnit.SECONDS);
                    assertEquals(target.voters(),
                            converged.membership().configuration().voters());
                    assertEquals(target.nodes(), converged.hostedNodes());
                }
            }
        }
    }

    @Test
    void peerPartitionDuringCatchUpKeepsSourceVoterUntilHeal() throws Exception {
        try (FaultNetwork network = new FaultNetwork();
             ClusterHarness cluster = ClusterHarness.typedWithLearnersAndHostingAndTransport(
                     temporary, 6, 3, ELECTION, List.of(GROUP, OTHER),
                     (node, group) -> new CounterStateMachine(),
                     (node, group) -> !node.equals(new NodeId("node-6"))
                             || group.equals(OTHER),
                     (node, aeron) -> new FaultTransportConfig(node, aeron, network))) {
            for (int index = 0; index < cluster.size(); index++) {
                network.register(cluster.id(index), cluster.endpoint(index));
            }
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0,
                    Duration.ofSeconds(20));
            int leader = cluster.leaderIndex(GROUP);
            cluster.server(leader).addLearner(GROUP, cluster.id(3))
                    .get(20, TimeUnit.SECONDS);
            cluster.server(leader).addLearner(GROUP, cluster.id(4))
                    .get(20, TimeUnit.SECONDS);
            byte[] command = new DefaultCommandCodec().encode(new CounterStateMachine.Add(3));
            cluster.server(leader).append(GROUP, command).get(10, TimeUnit.SECONDS);
            cluster.server(leader).captureSnapshot(GROUP).get(10, TimeUnit.SECONDS);
            NodeId targetNode = cluster.id(5);
            network.drop(envelope -> envelope.message().groupId().equals(GROUP)
                    && (envelope.source().equals(targetNode)
                            || envelope.target().equals(targetNode)));
            GroupPlacementTarget target = new GroupPlacementTarget(GROUP,
                    Set.of(cluster.id(0), cluster.id(1), targetNode),
                    Set.of(cluster.id(3), cluster.id(4)));
            Registry original = cluster.discovery().registry();
            Map<NodeId, String> providers = new java.util.HashMap<>();
            original.nodes().keySet().forEach(node -> providers.put(node, "aeron"));
            Registry clientRegistry = new Registry(original.clusterNodes(),
                    original.nodes(), providers);
            try (ReservedEndpoints endpoints = new ReservedEndpoints()) {
                NodeId clientId = new NodeId("rebalance-partition-control");
                Endpoint reply = new Endpoint("127.0.0.1", endpoints.reserve(clientId));
                endpoints.release(clientId);
                try (ControlClient control = new ControlClient(ClusterHarness.CLUSTER,
                        clientRegistry, new AeronTransportConfig(cluster.aeronDirectory(),
                                2001, 2048, 2000, false), reply, 128);
                     RebalanceExecutor executor = new RebalanceExecutor(
                             new RebalanceClientAdministration(control,
                                     Duration.ofSeconds(3)),
                             new RebalanceExecutionPolicy(1, 1, Duration.ofMillis(20),
                                     Duration.ofSeconds(5), Duration.ofSeconds(20),
                                     Duration.ofSeconds(5), Duration.ofSeconds(2)))) {
                    ExecutionException blocked = assertThrows(ExecutionException.class,
                            () -> executor.submit(target).get(15, TimeUnit.SECONDS));
                    assertEquals(io.hyperraft.control.rebalance.RebalanceFailure.Reason.TIMEOUT,
                            ((io.hyperraft.control.rebalance.RebalanceFailure)
                                    blocked.getCause()).reason());
                    assertEquals(Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                            cluster.server(cluster.leaderIndex(GROUP))
                                    .queryMembership(GROUP).configuration().voters());

                    network.clearRules();
                    RebalanceObservation converged = executor.submit(target)
                            .get(90, TimeUnit.SECONDS);
                    assertEquals(target.voters(),
                            converged.membership().configuration().voters());
                    assertEquals(target.nodes(), converged.hostedNodes());
                }
            }
        }
    }
}
