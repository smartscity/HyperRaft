package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.leadership.ClientLeadershipAdministration;
import io.hyperraft.control.leadership.LeadershipAdministration;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.LeadershipTransferIntent;
import io.hyperraft.control.leadership.LeadershipTransferJournal;
import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.leadership.TransferReason;
import io.hyperraft.control.leadership.TransferStage;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies journal-to-ControlClient-to-Aeron-to-Raft execution against durable replicas.
 */
class LeadershipControlAeronTest {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void singleStartAndFreshQuorumResolveActualLeaderEvenWhenStartReplyIsLost(boolean loseReply) throws Exception {
        var config = new ElectionConfig(Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
        try (var cluster = new ClusterHarness(directory, 3, config);
             var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            var timeout = Duration.ofSeconds(20);
            long deadline = System.nanoTime() + timeout.toNanos();
            int source = cluster.awaitCommittedLeader(ClusterHarness.GROUP, timeout);
            int target = (source + 1) % 3;
            cluster.await(() -> publishedPair(cluster, source, target),
                    Duration.ofNanos(deadline - System.nanoTime()));
            var controlId = new NodeId("leadership-control-test");
            var endpoint = new Endpoint("127.0.0.1", endpoints.reserve(controlId));
            endpoints.release(controlId);
            var principal = new ControlPrincipal("operator", Set.of(new RoleAssignment(Role.ADMIN,
                    new ControlResource.Cluster(ClusterHarness.CLUSTER))));
            var policy = new AuthorizationPolicy();
            AtomicInteger starts = new AtomicInteger();
            var metadata = directory.resolve("control");
            try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false), endpoint, 8);
                 var lock = new FileNodeIntentStore(metadata, ClusterHarness.CLUSTER, client.nodes());
                 var workers = new OperationCoordinator(policy, ignored -> {}, 2, 8, 32)) {
                var actual = new ClientLeadershipAdministration(ClusterHarness.CLUSTER, client);
                var administration = new LeadershipAdministration() {
                    @Override
                    public Set<NodeId> nodes() {
                        return actual.nodes();
                    }

                    @Override
                    public AdminReplicaState state(NodeId node, GroupId group, Duration timeout) {
                        return actual.state(node, group, timeout);
                    }

                    @Override
                    public AdminCapabilities capabilities(NodeId node, GroupId group, Duration timeout) {
                        return actual.capabilities(node, group, timeout);
                    }

                    @Override
                    public AdminPayload request(NodeId node, GroupId group, AdminTransferCommand command,
                                                Duration timeout) {
                        if (command instanceof AdminTransferCommand.Start) {
                            starts.incrementAndGet();
                            var response = actual.request(node, group, command, timeout);
                            if (loseReply) {
                                throw new TransferControlFailure(TransferReason.UNKNOWN_OUTCOME);
                            }
                            return response;
                        }
                        return actual.request(node, group, command, timeout);
                    }
                };
                try (var control = new LeadershipControl(ClusterHarness.CLUSTER,
                        new LeadershipTransferJournal(metadata, ClusterHarness.CLUSTER, UUID.randomUUID(), true),
                        new GovernanceReservations(), workers, administration, policy, ignored -> {}, 6)) {
                    UUID id = control.prepare(principal, ClusterHarness.GROUP, cluster.id(target), "prepare")
                            .operation().id().value();
                    cluster.await(() -> control.get(principal, id).phase() == TransferStage.Phase.PREPARED
                            || control.get(principal, id).operation().status().terminal(), Duration.ofSeconds(10));
                    assertEquals(TransferStage.Phase.PREPARED, control.get(principal, id).phase(),
                            control.get(principal, id).toString());
                    assertEquals(0, starts.get());
                    control.execute(principal, id, "execute");
                    control.execute(principal, id, "duplicate");
                    cluster.await(() -> "ALLOWED".equals(control.get(principal, id).retryAdmission()),
                            Duration.ofSeconds(15));
                    var outcome = control.get(principal, id);
                    assertEquals(loseReply ? TransferStage.Result.UNKNOWN_OUTCOME
                            : TransferStage.Result.TARGET_CONFIRMED, outcome.result(), outcome.toString());
                    assertEquals(LeadershipTransferIntent.Resolution.GOAL_OBSERVED, outcome.resolution());
                    assertEquals(target, cluster.leaderIndex(ClusterHarness.GROUP));
                    assertEquals(1, starts.get());
                    assertTrue(Long.parseLong(outcome.observedTerm()) > Long.parseLong(outcome.sourceTerm()));
                }
            }
        }
    }

    /**
     * Waits for both routing samples to cover the initial committed configuration.
     * The first leader sample can precede that commit. Control must still obtain
     * fresh quorum evidence itself during the single prepare attempt.
     */
    private static boolean publishedPair(ClusterHarness cluster, int source, int target) {
        var group = ClusterHarness.GROUP;
        var leader = cluster.server(source).replica(group).stateSample();
        var follower = cluster.server(target).replica(group).stateSample();
        return cluster.leaderIndex(group) == source
                && publishedVoter(leader) && publishedVoter(follower)
                && leader.role() == AdminReplicaState.Role.LEADER
                && follower.role() == AdminReplicaState.Role.FOLLOWER
                && leader.term() == cluster.server(source).view(group).currentTerm()
                && follower.term() == leader.term()
                && leader.nodeId().equals(follower.leaderId())
                && leader.membership().equals(follower.membership());
    }

    private static boolean publishedVoter(AdminReplicaState sample) {
        return sample != null && sample.lifecycle() == AdminReplicaState.Lifecycle.RUNNING
                && sample.membership().committed()
                && sample.membership().kind().equals("STABLE")
                && sample.membership().voters().contains(sample.nodeId())
                && sample.replication().durability() == AdminReplicaState.Durability.SYNC_CONFIRMED;
    }
}
