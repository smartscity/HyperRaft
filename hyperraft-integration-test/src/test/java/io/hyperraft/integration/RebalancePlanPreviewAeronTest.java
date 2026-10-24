package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.group.ClientGroupAdministration;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.rebalance.plan.*;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies immutable previews and hard dependency checks through actual Aeron Nodes and files.
 */
class RebalancePlanPreviewAeronTest {
    private static final GroupId GROUP = new GroupId("preview-g");
    private static final GroupId OTHER = new GroupId("preview-other");
    private static final Duration WAIT = Duration.ofSeconds(20);
    @TempDir Path directory;

    @Test
    void samplesWholeInventoryPersistsEffectsAndRejectsConfigAba() throws Exception {
        UUID authority = UUID.randomUUID();
        var election = new ElectionConfig(Duration.ofMillis(400), Duration.ofMillis(800), Duration.ofMillis(80));
        try (var cluster = ClusterHarness.governed(directory, 6, 3, election, List.of(GROUP, OTHER), authority,
                (node, group) -> new CounterStateMachine(),
                (node, group) -> !node.equals(new NodeId("node-6")) || group.equals(OTHER),
                (node, aeron) -> aeron); var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(GROUP) >= 0 && cluster.leaderIndex(OTHER) >= 0, WAIT);
            NodeId clientId = new NodeId("plan-preview-client");
            Endpoint endpoint = new Endpoint("127.0.0.1", endpoints.reserve(clientId));
            endpoints.release(clientId);
            Path metadata = directory.resolve("control-metadata");
            try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false), endpoint, 32);
                 var intents = new FileNodeIntentStore(metadata, ClusterHarness.CLUSTER, client.nodes())) {
                var inventory = new ControlInventory(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                        Set.of(GROUP, OTHER), new ClientGroupAdministration(client, Duration.ofSeconds(3)), intents, true);
                var administration = new ClientGovernedAdministration(client);
                var observer = new RebalanceObserver(ClusterHarness.CLUSTER, authority, administration);
                var builder = new RebalancePlanBuilder(inventory, observer, new PlacementPlanner());
                var request = new RebalancePlanRequest(List.of(GROUP.value()),
                        new RebalancePlanRequest.Constraints(List.of(), List.of(cluster.id(0).value())),
                        1, RebalancePlanBudget.DEFAULT);
                // Establish the real Admin route before the bounded preview; this
                // retries only read readiness and has a finite test deadline.
                cluster.await(() -> {
                    try {
                        observer.group(GROUP, RebalanceReadBudget.preview());
                        return true;
                    } catch (RuntimeException unavailable) {
                        return false;
                    }
                }, WAIT);
                var plan = builder.preview(UUID.randomUUID(), "admin", request, RebalanceReadBudget.preview());
                assertEquals(PreparedRebalancePlan.Eligibility.EXECUTABLE, plan.eligibility(), plan.blockers().toString());
                assertEquals(2, plan.dependencies().groups().size());
                assertEquals(List.of(GROUP.value()), plan.scope());
                assertEquals(List.of("node-6"), plan.targets().getFirst().prepareNodes());
                assertEquals(List.of("node-1"), plan.targets().getFirst().cleanupNodes());
                assertEquals(6, plan.targets().getFirst().temporaryHostedPeak());
                assertEquals(3, plan.targets().getFirst().voters().size());
                assertEquals(2, plan.targets().getFirst().learners().size());
                assertNull(plan.targets().getFirst().migrationEstimate().durationMillis());
                var removed = plan.effects().stream().filter(node -> node.nodeId().equals("node-1")).findFirst().orElseThrow();
                var added = plan.effects().stream().filter(node -> node.nodeId().equals("node-6")).findFirst().orElseThrow();
                assertEquals(-1, removed.hostedDelta());
                assertEquals(1, added.hostedDelta());
                assertEquals(2, removed.beforeHosted());
                assertEquals(1, added.beforeHosted());
                var store = new RebalancePlanStore(metadata, ClusterHarness.CLUSTER, authority,
                        true, new GovernanceReservations(), System.currentTimeMillis());
                String key = CanonicalGovernanceEncoding.digest("hyperraft-test-key-v1", "preview");
                store.create(plan, key, RebalancePlanCodec.requestDigest(request), System.currentTimeMillis());
                assertEquals(plan, new RebalancePlanStore(metadata, ClusterHarness.CLUSTER, authority,
                        false, new GovernanceReservations(), System.currentTimeMillis()).plan(plan.planId()));
                var preconditions = new RebalancePreconditions(inventory, observer);
                preconditions.check(plan, RebalanceProgress.empty(), RebalanceReadBudget.preview());
                intents.markDraining(cluster.id(5));
                assertEquals(RebalancePlanFailure.Reason.REPLAN_REQUIRED, assertThrows(RebalancePlanFailure.class,
                        () -> preconditions.check(plan, RebalanceProgress.empty(), RebalanceReadBudget.preview())).reason());
                intents.clearDraining(cluster.id(5));
                // Same member set after remove/add is still a different committed configuration.
                change(cluster, authority, AdminStepInput.Change.REMOVE_LEARNER, 4);
                change(cluster, authority, AdminStepInput.Change.ADD_LEARNER, 4);
                assertEquals(RebalancePlanFailure.Reason.REPLAN_REQUIRED, assertThrows(RebalancePlanFailure.class,
                        () -> preconditions.check(plan, RebalanceProgress.empty(), RebalanceReadBudget.preview())).reason());
                assertEquals(plan, store.plan(plan.planId()));
            }
        }
    }

    private static void change(ClusterHarness cluster, UUID authority, AdminStepInput.Change action, int target)
            throws Exception {
        int leader = cluster.leaderIndex(GROUP);
        var runtime = cluster.server(leader).replica(GROUP);
        long budget = Duration.ofSeconds(3).toNanos();
        var proof = runtime.transfers().confirm(UUID.randomUUID(), 0, null, null, budget).get(5, TimeUnit.SECONDS);
        var input = new AdminStepInput.Membership(action, cluster.id(target), null, false);
        var receiver = input.needsReceiver()
                ? new ReplicaIncarnation(cluster.server(target).replica(GROUP).stateSample().incarnation()) : null;
        var intent = new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(),
                ClusterHarness.CLUSTER, GROUP, cluster.id(leader), proof.incarnation().value(),
                new AdminStepVersions.Membership(proof.term(), proof.configurationLogIndex(),
                        proof.configurationDigest(), receiver), input);
        var ticket = runtime.governance().prepare(intent, budget).get(5, TimeUnit.SECONDS);
        runtime.governance().start(ticket, UUID.randomUUID(), budget).get(5, TimeUnit.SECONDS);
        cluster.await(() -> {
            try {
                return runtime.governance().inspect(ticket, UUID.randomUUID(), budget).get(5, TimeUnit.SECONDS)
                        .effectState() == AdminStepObservation.EffectState.COMPLETED;
            } catch (Exception unavailable) {
                return false;
            }
        }, WAIT);
    }
}
