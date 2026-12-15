package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.leadership.*;
import io.hyperraft.core.membership.model.*;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.rpc.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Actual Aeron/file verification at the governed Runtime and Node owner boundaries.
 *
 * <p>These tests do not substitute for v7 wire or durable Control plan acceptance.
 */
class GovernedStepAeronTest {
    private static final GroupId GROUP = new GroupId("governed-g");
    private static final GroupId OTHER = new GroupId("governed-other");
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final long BUDGET = Duration.ofSeconds(5).toNanos();
    private static final ElectionConfig ELECTION = new ElectionConfig(
            Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
    private final UUID authority = UUID.randomUUID();
    @TempDir Path directory;

    @Test
    void v7WireBindsActualOwnersAndPreservesLegacyReads() throws Exception {
        try (var cluster = cluster(null); var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            int leader = leader(cluster);
            var controlId = new NodeId("governance-test-client");
            var endpoint = new io.hyperraft.core.endpoint.Endpoint("127.0.0.1", endpoints.reserve(controlId));
            endpoints.release(controlId);
            try (var client = new io.hyperraft.client.admin.ControlClient(ClusterHarness.CLUSTER,
                    cluster.discovery().registry(), new io.hyperraft.transport.aeron.config.AeronTransportConfig(
                    cluster.aeronDirectory(), 2001, 2048, 2000, false), endpoint, 1)) {
                var initial = (AdminGovernancePayload.Observed) rpc(client, cluster.id(3),
                        new AdminGovernanceCommand.Observe(UUID.randomUUID(), BUDGET)).payload();
                assertEquals(HostingState.ABSENT, initial.observation().hosting().state());
                var seed = new GroupMembershipConfig(Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                        Set.of(cluster.id(3)));
                var intent = hosting(initial.observation(), new AdminStepInput.Ensure(seed));
                var prepared = (AdminGovernancePayload.Prepared) rpc(client, cluster.id(3),
                        new AdminGovernanceCommand.Prepare(intent, BUDGET)).payload();
                var invalid = client.request(cluster.id(3), OTHER,
                        new AdminGovernanceCommand.Start(prepared.ticket(), BUDGET), WAIT);
                assertThrows(Exception.class, () -> get(invalid));
                assertEquals(AdminReason.UPGRADE_REQUIRED, rpc(client, cluster.id(3),
                        new AdminCommand.EnsureReplica(seed)).reason());
                var created = (AdminGovernancePayload.Inspected) rpc(client, cluster.id(3),
                        new AdminGovernanceCommand.Start(prepared.ticket(), BUDGET)).payload();
                assertEquals(AdminStepObservation.EffectState.COMPLETED, created.observation().effectState());
                UUID nonce = UUID.randomUUID();
                var retired = (AdminGovernancePayload.Retired) rpc(client, cluster.id(3),
                        new AdminGovernanceCommand.Retire(prepared.ticket(), UUID.randomUUID(), nonce, BUDGET)).payload();
                assertEquals(nonce, retired.retirement().observation().nonce());
                assertTrue(retired.retirement().observation().safeToClose());

                var source = (AdminGovernancePayload.Observed) rpc(client, cluster.id(leader),
                        new AdminGovernanceCommand.Observe(UUID.randomUUID(), BUDGET)).payload();
                assertNotNull(source.observation().confirmation());
                var memberTicket = ((AdminGovernancePayload.Prepared) rpc(client, cluster.id(leader),
                        new AdminGovernanceCommand.Prepare(
                                membership(cluster, leader, AdminStepInput.Change.ADD_LEARNER, 3), BUDGET)).payload()).ticket();
                assertEquals(AdminStatus.SUCCESS, rpc(client, cluster.id(leader),
                        new AdminGovernanceCommand.Start(memberTicket, BUDGET)).status());
                completed(cluster, leader, memberTicket);
                var memberResult = (AdminGovernancePayload.Inspected) rpc(client, cluster.id(leader),
                        new AdminGovernanceCommand.Inspect(memberTicket, UUID.randomUUID(), BUDGET)).payload();
                assertNotNull(memberResult.observation().confirmation());
                assertInstanceOf(AdminStepEffect.Membership.class, memberResult.observation().outcome());
                assertNotNull(rpc(client, cluster.id(leader), new AdminCommand.Observe()).nodeView());
                assertInstanceOf(AdminReplicaState.class,
                        rpc(client, cluster.id(leader), new AdminCommand.ObserveReplicaState(null)).payload());
            }
        }
    }

    @Test
    void membershipAndHostingConsumeOnceRetireAndRecoverAttributedCleanup() throws Exception {
        try (var cluster = cluster(null)) {
            cluster.startAll();
            int leader = leader(cluster);
            var receiver = cluster.server(3);
            var state = receiver.governance().observe(GROUP, UUID.randomUUID(), null);
            var seed = new GroupMembershipConfig(Set.of(cluster.id(0), cluster.id(1), cluster.id(2)),
                    Set.of(cluster.id(3)));
            var ensure = hosting(state, new AdminStepInput.Ensure(seed));
            assertThrows(AdminStepFailure.class, () -> receiver.ensureReplica(GROUP, seed));
            var ticket = receiver.governance().prepare(ensure, BUDGET);
            var created = receiver.governance().start(ticket, UUID.randomUUID(), BUDGET);
            assertEquals(AdminStepObservation.EffectState.COMPLETED, created.effectState());
            var attached = receiver.replica(GROUP);
            assertEquals(created.outcome(), receiver.governance().start(
                    ticket, UUID.randomUUID(), BUDGET).outcome());
            assertSame(attached, receiver.replica(GROUP));
            cluster.stop(3);
            cluster.start(3);
            var recovered = cluster.server(3).governance().inspect(ticket, UUID.randomUUID());
            assertEquals(created.outcome(), recovered.outcome());
            assertNotEquals(ticket.issuerIncarnation(), recovered.ownerIncarnation());
            assertThrows(AdminStepFailure.class,
                    () -> cluster.server(3).governance().start(ticket, UUID.randomUUID(), BUDGET));

            var add = membership(cluster, leader, AdminStepInput.Change.ADD_LEARNER, 3);
            var runtime = cluster.server(leader).replica(GROUP);
            assertThrows(Exception.class, () -> get(runtime.addLearner(cluster.id(3))));
            var addTicket = get(runtime.governance().prepare(add, BUDGET));
            var otherVoter = leader == 0 ? 1 : 0;
            var targetState = cluster.server(otherVoter).replica(GROUP).stateSample();
            var transfer = new TransferIntent(UUID.randomUUID(), cluster.id(otherVoter),
                    new ReplicaIncarnation(targetState.incarnation()), TransferIntent.digest(
                    ClusterHarness.CLUSTER, GROUP, cluster.id(otherVoter), TransferPurpose.TRANSFER),
                    TransferPurpose.TRANSFER, null);
            assertThrows(Exception.class, () -> get(runtime.transfers().prepare(transfer, BUDGET)));
            get(runtime.governance().start(addTicket, UUID.randomUUID(), BUDGET));
            var added = completed(cluster, leader, addTicket);
            long index = ((AdminStepEffect.Membership) added.outcome()).configurationLogIndex();
            get(runtime.governance().start(addTicket, UUID.randomUUID(), BUDGET));
            assertEquals(index, runtime.queryMembership().configurationLogIndex());
            assertNotNull(added.confirmation());

            var remove = get(runtime.governance().prepare(
                    membership(cluster, leader, AdminStepInput.Change.REMOVE_LEARNER, 3), BUDGET));
            get(runtime.governance().start(remove, UUID.randomUUID(), BUDGET));
            completed(cluster, leader, remove);
            var proof = get(runtime.transfers().confirm(UUID.randomUUID(), 0, null, null, BUDGET));
            var removal = new CommittedRemoval(GROUP, cluster.id(3), runtime.queryMembership(),
                    proof.readIndex(), cluster.id(leader), proof.term());
            var beforeDelete = cluster.server(3).governance().observe(GROUP, UUID.randomUUID(), null);
            var destroy = cluster.server(3).governance().prepare(
                    hosting(beforeDelete, new AdminStepInput.Destroy(removal, proof)), BUDGET);
            var deleted = cluster.server(3).governance().start(destroy, UUID.randomUUID(), BUDGET);
            assertEquals(HostingState.CLEANED, ((AdminStepEffect.Hosting) deleted.outcome()).state());
            assertFalse(cluster.server(3).replicas().containsKey(GROUP));
            cluster.stop(3);
            cluster.start(3);
            assertEquals(deleted.outcome(), cluster.server(3).governance().inspect(
                    destroy, UUID.randomUUID()).outcome());
            assertFalse(cluster.server(3).replicas().containsKey(GROUP));
            assertTrue(cluster.server(3).replicas().containsKey(OTHER));
        }
    }

    @Test
    void retireRejectsDelayedStartAndNoopCompletionDoesNotBlockANewStep() throws Exception {
        try (var cluster = cluster(null)) {
            cluster.startAll();
            int leader = leader(cluster);
            var runtime = cluster.server(leader).replica(GROUP);
            long original = runtime.queryMembership().configurationLogIndex();
            var intent = membership(cluster, leader, AdminStepInput.Change.REMOVE_LEARNER, 3);
            var ticket = get(runtime.governance().prepare(intent, BUDGET));
            var retired = get(runtime.governance().retire(
                    ticket, UUID.randomUUID(), UUID.randomUUID(), BUDGET));
            assertTrue(retired.observation().safeToClose());
            assertThrows(Exception.class,
                    () -> get(runtime.governance().start(ticket, UUID.randomUUID(), BUDGET)));
            var next = get(runtime.governance().prepare(
                    membership(cluster, leader, AdminStepInput.Change.REMOVE_LEARNER, 3), BUDGET));
            assertTrue(next.issuerSequence() > ticket.issuerSequence());
            get(runtime.governance().start(next, UUID.randomUUID(), BUDGET));
            assertEquals(original, runtime.queryMembership().configurationLogIndex());
            assertEquals(AdminStepObservation.EffectState.COMPLETED, completed(cluster, leader, next).effectState());
            cluster.stop(leader);
            cluster.start(leader);
            int current = leader(cluster);
            assertThrows(Exception.class, () -> get(cluster.server(leader).replica(GROUP).governance().start(
                    next, UUID.randomUUID(), BUDGET)));
            var unknown = get(cluster.server(current).replica(GROUP).governance().inspect(
                    next, UUID.randomUUID(), BUDGET));
            assertTrue(unknown.safeToClose());
            assertEquals(AdminStepObservation.EffectState.UNKNOWN, unknown.effectState());
        }
    }

    @Test
    void acceptedConfigurationRemainsPendingAfterRetireUntilQuorumHeals() throws Exception {
        try (var network = new FaultNetwork(); var cluster = cluster(network)) {
            for (int i = 0; i < cluster.size(); i++) {
                network.register(cluster.id(i), cluster.endpoint(i));
            }
            cluster.startAll();
            int leader = leader(cluster);
            var receiver = cluster.server(3);
            var ensure = hosting(receiver.governance().observe(GROUP, UUID.randomUUID(), null),
                    new AdminStepInput.Ensure(new GroupMembershipConfig(
                            Set.of(cluster.id(0), cluster.id(1), cluster.id(2)), Set.of(cluster.id(3)))));
            var hostingTicket = receiver.governance().prepare(ensure, BUDGET);
            receiver.governance().start(hostingTicket, UUID.randomUUID(), BUDGET);
            var runtime = cluster.server(leader).replica(GROUP);
            var ticket = get(runtime.governance().prepare(
                    membership(cluster, leader, AdminStepInput.Change.ADD_LEARNER, 3), BUDGET));
            network.drop(envelope -> envelope.message().groupId().equals(GROUP)
                    && envelope.message().type() == MessageType.REPLICATION_RESULT);
            get(runtime.governance().start(ticket, UUID.randomUUID(), BUDGET));
            var pending = get(runtime.governance().retire(
                    ticket, UUID.randomUUID(), UUID.randomUUID(), BUDGET)).observation();
            assertEquals(AdminStepObservation.EffectState.ACCEPTED_PENDING, pending.effectState());
            assertFalse(pending.safeToClose());
            get(runtime.governance().start(ticket, UUID.randomUUID(), BUDGET));
            network.clearRules();
            var finished = completed(cluster, leader, ticket);
            assertTrue(finished.safeToClose());
            assertTrue(runtime.queryMembership().configuration().learners().contains(cluster.id(3)));
        }
    }

    private ClusterHarness cluster(FaultNetwork faults) {
        return ClusterHarness.governed(directory, 4, 3, ELECTION, List.of(GROUP, OTHER), authority,
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-4")) || group.equals(OTHER),
                (node, aeron) -> faults == null ? aeron : new FaultTransportConfig(node, aeron, faults));
    }

    private int leader(ClusterHarness cluster) throws Exception {
        // The fourth Node hosts OTHER only until the test issues Ensure.
        cluster.await(() -> ElectionPrefix.converged(cluster, GROUP, 3), WAIT);
        int leader = cluster.leaderIndex(GROUP);
        get(cluster.server(leader).replica(GROUP).transfers().confirm(UUID.randomUUID(), 0, null, null, BUDGET));
        return leader;
    }

    private AdminStepIntent membership(ClusterHarness cluster, int leader, AdminStepInput.Change action,
                                       int target) throws Exception {
        var runtime = cluster.server(leader).replica(GROUP);
        var proof = get(runtime.transfers().confirm(UUID.randomUUID(), 0, null, null, BUDGET));
        var input = new AdminStepInput.Membership(action, cluster.id(target), null, false);
        var targetIncarnation = input.needsReceiver()
                ? new ReplicaIncarnation(cluster.server(target).replica(GROUP).stateSample().incarnation()) : null;
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), ClusterHarness.CLUSTER,
                GROUP, cluster.id(leader), proof.incarnation().value(), new AdminStepVersions.Membership(
                proof.term(), proof.configurationLogIndex(), proof.configurationDigest(), targetIncarnation), input);
    }

    private AdminStepIntent hosting(GovernanceObservation actual, AdminStepInput input) {
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), actual.clusterId(),
                actual.groupId(), actual.nodeId(), actual.nodeIncarnation(), actual.hosting(), input);
    }

    private AdminStepObservation completed(ClusterHarness cluster, int leader, AdminStepTicket ticket)
            throws Exception {
        long until = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < until) {
            var value = get(cluster.server(leader).replica(GROUP).governance().inspect(
                    ticket, UUID.randomUUID(), BUDGET));
            if (value.effectState() == AdminStepObservation.EffectState.COMPLETED
                    && value.confirmation() != null) {
                return value;
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
        throw new AssertionError("governed step did not complete");
    }

    private static <T> T get(CompletableFuture<T> future) throws Exception {
        return future.get(10, TimeUnit.SECONDS);
    }

    private static AdminResponse rpc(io.hyperraft.client.admin.ControlClient client, NodeId node,
                                     AdminCommand command) throws Exception {
        return get(client.request(node, GROUP, command, Duration.ofSeconds(5)));
    }
}
