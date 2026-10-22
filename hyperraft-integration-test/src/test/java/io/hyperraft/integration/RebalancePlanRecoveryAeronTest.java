package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.group.ClientGroupAdministration;
import io.hyperraft.control.leadership.ClientLeadershipAdministration;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.LeadershipTransferJournal;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.rebalance.plan.*;
import io.hyperraft.control.security.*;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.*;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.*;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Loses an actual Admin Start result, then reopens Control objects and reconciles the exact ticket.
 *
 * <p>Servers use real Aeron and independent disks. This is object restart
 * acceptance; a separate process-kill test remains necessary for full acceptance.
 */
class RebalancePlanRecoveryAeronTest {
    private static final GroupId GROUP = new GroupId("plan-recovery");
    private static final GroupId OTHER = new GroupId("recovery-unselected");
    @TempDir Path directory;

    @Test
    void unknownStartSurvivesReopenCheckAndResumeWithoutDuplicateEffect() throws Exception {
        UUID authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        try (var cluster = ClusterHarness.governed(directory, 6, 3, election, List.of(GROUP, OTHER), authority,
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> aeron); var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0, Duration.ofSeconds(20));
            NodeId oldLeader = cluster.id(cluster.leaderIndex(GROUP));
            NodeId clientId = new NodeId("plan-recovery-client");
            Endpoint endpoint = new Endpoint("127.0.0.1", endpoints.reserve(clientId));
            endpoints.release(clientId);
            Path metadata = directory.resolve("control");
            var admin = new ControlPrincipal("admin", Set.of(new RoleAssignment(Role.ADMIN,
                    new ControlResource.Cluster(ClusterHarness.CLUSTER))));
            try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false), endpoint, 64);
                 var intents = new FileNodeIntentStore(metadata, ClusterHarness.CLUSTER, client.nodes())) {
                var remote = new LostReply(new ClientGovernedAdministration(client));
                var inventory = new ControlInventory(ClusterHarness.CLUSTER, cluster.discovery().registry(), Set.of(GROUP, OTHER),
                        new ClientGroupAdministration(client, Duration.ofSeconds(3)), intents, true);
                var observer = new RebalanceObserver(ClusterHarness.CLUSTER, authority, remote);
                cluster.await(() -> {
                    try {
                        observer.group(GROUP, RebalanceReadBudget.preview());
                        return true;
                    } catch (RuntimeException unavailable) {
                        return false;
                    }
                }, Duration.ofSeconds(20));
                PreparedRebalancePlan plan;
                UUID operationId;
                UUID firstStep;
                try (var first = fixture(metadata, authority, inventory, client, remote, true)) {
                    plan = first.control().preview(admin, new RebalancePlanRequest(List.of(GROUP.value()),
                            new RebalancePlanRequest.Constraints(List.of(), List.of(oldLeader.value())), 1,
                            new RebalancePlanBudget(90_000, 5000, 20, 1, 300_000)), "preview");
                    assertEquals(PreparedRebalancePlan.Eligibility.EXECUTABLE, plan.eligibility(), plan.blockers().toString());
                    remote.dropNext = true;
                    operationId = first.control().execute(admin, plan.planId(), RebalancePlanCodec.digest(plan), 1, "execute")
                            .operationId();
                    var unknown = await(first.control(), admin, operationId);
                    assertEquals(RebalanceExecutionIntent.Status.INDETERMINATE, unknown.status(), unknown.toString());
                    assertFalse(unknown.released());
                    firstStep = ((RebalanceStage.Admin) unknown.stage()).step().intent().stepId();
                    assertEquals(1, remote.starts.get(firstStep).get());
                }
                int beforeReopen = remote.requests.get();
                try (var reopened = fixture(metadata, authority, inventory, client, remote, false)) {
                    assertEquals(beforeReopen, remote.requests.get(), "opening Control must not contact Servers");
                    var unknown = reopened.control().get(admin, operationId);
                    assertEquals(operationId, reopened.control().execute(admin, plan.planId(),
                            RebalancePlanCodec.digest(plan), 1, "different-execute").operationId());
                    assertEquals(beforeReopen, remote.requests.get());
                    assertThrows(RebalancePlanFailure.class, () -> reopened.control().recover(admin, operationId,
                            RebalanceAttempt.Mode.RESUME, unknown.revision(), "unsafe-resume"));
                    remote.blackout = false;
                    var checked = reopened.control().recover(admin, operationId,
                            RebalanceAttempt.Mode.CHECK, unknown.revision(), "check");
                    assertEquals(checked.attempt().attemptId(), reopened.control().recover(admin, operationId,
                            RebalanceAttempt.Mode.CHECK, unknown.revision(), "check").attempt().attemptId());
                    var settled = await(reopened.control(), admin, operationId);
                    assertTrue(settled.stage().safeToClose(), settled.toString());
                    assertEquals(1, remote.starts.get(firstStep).get());
                    assertThrows(RebalancePlanFailure.class, () -> reopened.control().recover(admin, operationId,
                            RebalanceAttempt.Mode.RESUME, unknown.revision(), "stale-resume"));
                    reopened.control().recover(admin, operationId, RebalanceAttempt.Mode.RESUME, settled.revision(), "resume");
                    var complete = await(reopened.control(), admin, operationId);
                    assertEquals(RebalanceExecutionIntent.Status.COMPLETED, complete.status(), complete.toString());
                    assertEquals(1, remote.starts.get(firstStep).get());
                    assertTrue(remote.starts.values().stream().allMatch(value -> value.get() == 1));
                    assertEquals(3, complete.attempt().number());
                }
            }
        }
    }

    private Fixture fixture(Path metadata, UUID authority, ControlInventory inventory,
                            ControlClient client, GovernedAdministration remote, boolean initialize) {
        var auth = new AuthorizationPolicy();
        var guards = new GovernanceReservations();
        var workers = new OperationCoordinator(auth, ignored -> {}, 1, 2, 16);
        var leadership = new LeadershipControl(ClusterHarness.CLUSTER,
                new LeadershipTransferJournal(metadata, ClusterHarness.CLUSTER, authority, initialize),
                guards, workers, new ClientLeadershipAdministration(ClusterHarness.CLUSTER, client),
                auth, ignored -> {}, 7);
        var store = new RebalancePlanStore(metadata, ClusterHarness.CLUSTER, authority, initialize,
                guards, System.currentTimeMillis());
        var control = new RebalancePlanControl(inventory, store, remote, leadership, workers, auth, ignored -> {});
        return new Fixture(control, leadership, workers);
    }

    private static RebalanceExecutionIntent await(RebalancePlanControl control, ControlPrincipal principal, UUID id)
            throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(100).toNanos();
        RebalanceExecutionIntent current;
        do {
            current = control.get(principal, id);
            if (current.attempt().finished() && !control.active(id)) {
                return current;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        } while (System.nanoTime() < deadline);
        throw new AssertionError(current);
    }

    private record Fixture(RebalancePlanControl control, LeadershipControl leadership, OperationCoordinator workers)
            implements AutoCloseable {
        @Override
        public void close() {
            control.close();
            leadership.close();
            workers.close();
        }
    }

    private static final class LostReply implements GovernedAdministration {
        private final GovernedAdministration delegate;
        private final AtomicInteger requests = new AtomicInteger();
        private final Map<UUID, AtomicInteger> starts = new ConcurrentHashMap<>();
        private volatile boolean dropNext;
        private volatile boolean blackout;

        private LostReply(GovernedAdministration delegate) {
            this.delegate = delegate;
        }

        @Override
        public Set<NodeId> nodes() {
            return delegate.nodes();
        }

        @Override
        public AdminNodeView observe(NodeId node, GroupId group, Duration timeout) {
            requests.incrementAndGet();
            return delegate.observe(node, group, timeout);
        }

        @Override
        public AdminPayload request(NodeId node, GroupId group, AdminCommand command, Duration timeout) {
            requests.incrementAndGet();
            if (blackout && (command instanceof AdminGovernanceCommand.Observe
                    || command instanceof AdminGovernanceCommand.Inspect)) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
            }
            if (command instanceof AdminGovernanceCommand.Start start) {
                starts.computeIfAbsent(start.ticket().stepId(), ignored -> new AtomicInteger()).incrementAndGet();
            }
            var result = delegate.request(node, group, command, timeout);
            if (command instanceof AdminGovernanceCommand.Start && dropNext) {
                dropNext = false;
                blackout = true;
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
            }
            return result;
        }
    }
}
