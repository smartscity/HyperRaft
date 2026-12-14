package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.WriteStatus;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Exercises correlated loss of both real Aeron Servers in a logical zone.
 *
 * <p>The six Servers share one JVM and use separate on-disk Node state. This
 * fixture checks Raft behavior under Node stops, not physical AZ independence.
 */
final class ThreeZoneFailoverAeronTest {
    private static final GroupId GROUP = new GroupId("three-zone-counter");
    private static final Duration WAIT = Duration.ofSeconds(20);
    private static final long STEP_NANOS = Duration.ofSeconds(5).toNanos();
    private final UUID authority = UUID.randomUUID();
    private final Map<NodeId, CounterStateMachine> counters = new ConcurrentHashMap<>();

    @Test
    void losingLeaderZoneRetainsCommittedHistoryAndRejoiningReplicasCatchUp(@TempDir Path root)
            throws Exception {
        try (var cluster = cluster(root)) {
            Zone original = startGroup(cluster);
            var leader = cluster.server(original.voter);
            var membership = leader.queryMembership(GROUP);
            long term = leader.view(GROUP).currentTerm();
            try (var client = client(cluster, original)) {
                assertEquals(7L, client.execute(GROUP, new CounterStateMachine.Add(7), WAIT)
                        .toCompletableFuture().get(25, TimeUnit.SECONDS));
            }

            var formerCounter = counters.get(cluster.id(original.voter));
            original.stop(cluster);
            Zone successor = awaitLeader(cluster);
            var elected = cluster.server(successor.voter);
            assertNotEquals(original, successor);
            assertTrue(elected.view(GROUP).currentTerm() > term);
            assertEquals(membership, elected.queryMembership(GROUP));
            try (var client = client(cluster, successor)) {
                assertEquals(7L, client.query(GROUP, new CounterStateMachine.Value())
                        .toCompletableFuture().get(25, TimeUnit.SECONDS));
                assertEquals(12L, client.execute(GROUP, new CounterStateMachine.Add(5), WAIT)
                        .toCompletableFuture().get(25, TimeUnit.SECONDS));
            }

            cluster.start(original.voter);
            cluster.start(original.partner);
            assertNotSame(formerCounter, counters.get(cluster.id(original.voter)));
            cluster.await(() -> membership.configuration().participants().stream()
                    .allMatch(id -> counters.get(id).appliedAmounts().equals(List.of(7L, 5L))), WAIT);
            assertEquals(membership, cluster.server(original.voter).queryMembership(GROUP));
        }
    }

    @Test
    void oneSurvivingVoterAndItsLearnerCannotCommit(@TempDir Path root) throws Exception {
        try (var cluster = cluster(root)) {
            Zone survivor = startGroup(cluster);
            var leader = cluster.server(survivor.voter);
            var learner = cluster.server(survivor.partner);
            try (var client = client(cluster, survivor)) {
                assertEquals(7L, client.execute(GROUP, new CounterStateMachine.Add(7), WAIT)
                        .toCompletableFuture().get(25, TimeUnit.SECONDS));
                long committed = leader.view(GROUP).commitIndex();
                cluster.await(() -> learner.applyView(GROUP).appliedIndex() >= committed, WAIT);
                for (Zone zone : Zone.values()) {
                    if (zone != survivor) {
                        zone.stop(cluster);
                    }
                }

                var minority = Set.of(cluster.id(survivor.voter), cluster.id(survivor.partner));
                assertFalse(leader.queryMembership(GROUP).hasQuorum(minority));
                var write = client.execute(GROUP, new CounterStateMachine.Add(5), Duration.ofSeconds(2))
                        .toCompletableFuture();
                var failure = assertThrows(ExecutionException.class, () -> write.get(10, TimeUnit.SECONDS));
                assertEquals(WriteStatus.UNKNOWN_OUTCOME, assertInstanceOf(WriteFailure.class, failure.getCause()).status());
                cluster.await(() -> learner.view(GROUP).lastLogIndex() > committed, WAIT);
                assertEquals(committed, leader.view(GROUP).commitIndex());
                assertEquals(committed, learner.view(GROUP).commitIndex());
                for (var node : minority) {
                    assertEquals(List.of(7L), counters.get(node).appliedAmounts());
                }
            }
        }
    }

    private ClusterHarness cluster(Path root) {
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        return ClusterHarness.governed(root, 6, 3, election, List.of(GROUP), authority,
                (node, group) -> {
                    var counter = new CounterStateMachine();
                    counters.put(node, counter);
                    return counter;
                }, (node, group) -> true, (node, aeron) -> aeron);
    }

    /**
     * The harness prehosts three potential Learners. Admit two into the actual
     * committed Membership, including the Leader's partner, and leave one spare.
     */
    private Zone startGroup(ClusterHarness cluster) throws Exception {
        cluster.startAll();
        Zone leader = awaitLeader(cluster);
        var server = cluster.server(leader.voter);
        cluster.await(() -> server.applyView(GROUP).appliedIndex() > 0, WAIT);
        Zone second = leader == Zone.A ? Zone.B : Zone.A;
        addLearner(cluster, leader, leader.partner);
        addLearner(cluster, leader, second.partner);
        var membership = server.queryMembership(GROUP);
        assertEquals(Set.of(cluster.id(0), cluster.id(1), cluster.id(2)), membership.configuration().voters());
        assertEquals(Set.of(cluster.id(leader.partner), cluster.id(second.partner)),
                membership.configuration().learners());
        return leader;
    }

    private void addLearner(ClusterHarness cluster, Zone leader, int target) throws Exception {
        var owner = cluster.server(leader.voter).replica(GROUP);
        var proof = owner.transfers().confirm(UUID.randomUUID(), 0, null, null, STEP_NANOS)
                .get(10, TimeUnit.SECONDS);
        var receiver = new ReplicaIncarnation(cluster.server(target).replica(GROUP).stateSample().incarnation());
        var expected = new AdminStepVersions.Membership(proof.term(), proof.configurationLogIndex(),
                proof.configurationDigest(), receiver);
        var input = new AdminStepInput.Membership(AdminStepInput.Change.ADD_LEARNER, cluster.id(target), null, false);
        var intent = new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), ClusterHarness.CLUSTER,
                GROUP, proof.leaderId(), proof.incarnation().value(), expected, input);
        var ticket = owner.governance().prepare(intent, STEP_NANOS).get(10, TimeUnit.SECONDS);
        owner.governance().start(ticket, UUID.randomUUID(), STEP_NANOS).get(10, TimeUnit.SECONDS);
        cluster.await(() -> {
            var observation = owner.governance().inspect(ticket, UUID.randomUUID(), STEP_NANOS)
                    .orTimeout(10, TimeUnit.SECONDS).join();
            return observation.effectState() == AdminStepObservation.EffectState.COMPLETED
                    && observation.confirmation() != null;
        }, WAIT);
    }

    private static Zone awaitLeader(ClusterHarness cluster) {
        cluster.await(() -> cluster.leaderIndex(GROUP) >= 0, WAIT);
        int elected = cluster.leaderIndex(GROUP);
        for (Zone zone : Zone.values()) {
            if (elected == zone.voter) {
                return zone;
            }
        }
        throw new AssertionError("Expected one elected Voter, found " + cluster.activeViews(GROUP));
    }

    private static HyperRaftClient client(ClusterHarness cluster, Zone leader) {
        try (var ports = new ReservedEndpoints()) {
            var id = new NodeId("zone-test-client");
            var reply = new Endpoint("127.0.0.1", ports.reserve(id));
            ports.release(id);
            return HyperRaftClient.builder()
                    .clusterId(ClusterHarness.CLUSTER)
                    .discovery(cluster.discovery())
                    .transport(new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false))
                    .replyEndpoint(reply)
                    .bootstrapNodes(List.of(cluster.id(leader.voter)))
                    .writeRetryPolicy(WriteRetryPolicy.NONE)
                    .build();
        }
    }

    /**
     * Zero-based Server indices map A to nodes 1/4, B to 2/5 and C to 3/6.
     */
    private enum Zone {
        A(0, 3), B(1, 4), C(2, 5);

        private final int voter;
        private final int partner;

        Zone(int voter, int partner) {
            this.voter = voter;
            this.partner = partner;
        }

        void stop(ClusterHarness cluster) {
            cluster.stop(voter);
            cluster.stop(partner);
        }
    }
}
