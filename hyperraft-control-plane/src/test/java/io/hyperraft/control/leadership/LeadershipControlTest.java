package io.hyperraft.control.leadership;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.security.AuthorizationFailure;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.rpc.AdminCapabilities;
import io.hyperraft.transport.rpc.AdminPayload;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks Control's send/publication/restart rules with deterministic remote outcomes.
 * Actual Raft, networking and browser evidence belongs to integration acceptance.
 */
class LeadershipControlTest {
    private static final ClusterId CLUSTER = new ClusterId("control-test");
    private static final GroupId GROUP = new GroupId("g1");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final ControlPrincipal ADMIN = principal(Role.ADMIN);
    @TempDir Path directory;

    @Test
    void delegatedChildCompletesOnSingleSharedWorkerAndNeverRunsTwice() throws Exception {
        var remote = new Remote();
        var authorization = new AuthorizationPolicy();
        var reservations = new GovernanceReservations();
        var parent = io.hyperraft.control.operation.OperationId.create();
        UUID child = UUID.randomUUID();
        var scope = Set.<ControlResource>of(new ControlResource.Group(CLUSTER, GROUP));
        reservations.restore(scope, parent, GovernanceReservations.Layer.REBALANCE);
        try (var workers = new OperationCoordinator(authorization, ignored -> {}, 1, 1, 8);
             var control = new LeadershipControl(CLUSTER,
                     new LeadershipTransferJournal(directory, CLUSTER, UUID.randomUUID(), true),
                     reservations, workers, remote, authorization, ignored -> {}, 6)) {
            var completed = new java.util.concurrent.CompletableFuture<LeadershipTransferIntent>();
            workers.executeGoverned(() -> {
                try {
                    completed.complete(control.runChild(ADMIN, GROUP, B, parent.value(), child));
                } catch (Throwable failure) {
                    completed.completeExceptionally(failure);
                }
            });
            var result = completed.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(result.released());
            assertEquals(TransferStage.Result.TARGET_CONFIRMED,
                    ((TransferStage.Finished) result.stage()).result());
            assertEquals(result, control.runChild(ADMIN, GROUP, B, parent.value(), child));
            assertEquals(1, remote.starts.get());
            assertEquals(parent, reservations.holder(scope.iterator().next()));
        }
    }

    @Test
    void predeterminedChildRequiresDurableParentAndCannotBeExecutedThroughStandaloneAdmission() throws Exception {
        var remote = new Remote();
        var authorization = new AuthorizationPolicy();
        var reservations = new GovernanceReservations();
        var parent = io.hyperraft.control.operation.OperationId.create();
        UUID child = UUID.randomUUID();
        var scope = Set.<ControlResource>of(new ControlResource.Group(CLUSTER, GROUP));
        try (var workers = new OperationCoordinator(authorization, ignored -> {}, 2, 8, 32);
             var control = new LeadershipControl(CLUSTER,
                     new LeadershipTransferJournal(directory, CLUSTER, UUID.randomUUID(), true),
                     reservations, workers, remote, authorization, ignored -> {}, 6)) {
            assertThrows(RuntimeException.class,
                    () -> control.prepareChild(ADMIN, GROUP, B, "child", parent.value(), child));
            assertEquals(0, remote.requests.get());
            reservations.restore(scope, parent, GovernanceReservations.Layer.REBALANCE);
            var accepted = control.prepareChild(ADMIN, GROUP, B, "child", parent.value(), child);
            assertEquals(child, accepted.operation().id().value());
            assertThrows(io.hyperraft.control.node.ControlMetadataFailure.class,
                    () -> control.validateRebalanceParents((p, c) -> false));
            control.validateRebalanceParents((p, c) -> p.equals(parent.value()) && c.equals(child));
            await(control, child, value -> value.phase() == TransferStage.Phase.PREPARED);
            assertThrows(RuntimeException.class, () -> control.execute(ADMIN, child, "bare-child"));
            assertThrows(RuntimeException.class, () -> control.prepareChild(
                    ADMIN, GROUP, B, "child", parent.value(), UUID.randomUUID()));
            control.executeChild(ADMIN, child, parent.value(), "execute-child");
            await(control, child, value -> value.operation().status() == OperationStatus.SUCCEEDED);
            assertEquals(1, remote.starts.get());
            assertEquals(parent, reservations.holder(scope.iterator().next()));
            reservations.releaseDurable(scope, parent, GovernanceReservations.Layer.REBALANCE, () -> {});
            assertThrows(RuntimeException.class,
                    () -> control.executeChild(ADMIN, child, parent.value(), "execute-child-again"));
        }
    }

    @Test
    void preparesWithoutSendingAndConcurrentExecuteKeysConsumeOnlyOnce() throws Exception {
        var remote = new Remote();
        try (var fixture = open(remote, UUID.randomUUID(), true)) {
            var accepted = fixture.control.prepare(ADMIN, GROUP, B, "prepare");
            UUID id = accepted.operation().id().value();
            var prepared = await(fixture.control, id, view -> view.phase() == TransferStage.Phase.PREPARED);
            assertEquals(0, remote.starts.get());
            assertEquals(id, fixture.control.prepare(ADMIN, GROUP, B, "prepare").operation().id().value());
            assertThrows(RuntimeException.class, () -> fixture.control.prepare(ADMIN, GROUP, C, "prepare"));
            var first = java.util.concurrent.CompletableFuture.runAsync(
                    () -> fixture.control.execute(ADMIN, id, "execute-1"));
            var second = java.util.concurrent.CompletableFuture.runAsync(
                    () -> fixture.control.execute(ADMIN, id, "execute-2"));
            first.get();
            second.get();
            var result = await(fixture.control, id, view -> view.operation().status().terminal());
            assertEquals(OperationStatus.SUCCEEDED, result.operation().status(), result.toString());
            assertEquals(TransferStage.Result.TARGET_CONFIRMED, result.result());
            assertEquals("ALLOWED", result.retryAdmission());
            assertEquals(1, remote.starts.get());
            fixture.control.execute(ADMIN, id, "execute-3");
            assertEquals(1, remote.starts.get());
            assertTrue(Long.parseLong(result.operationRevision()) > Long.parseLong(prepared.operationRevision()));
            assertTrue(fixture.control.history(ADMIN, id).events().size() > 2);
        }
    }

    @Test
    void restartNeverReplaysAndOnlyExplicitVersionBoundRecoveryCanAdvanceTerm() throws Exception {
        var remote = new Remote();
        remote.loseStart = true;
        UUID store = UUID.randomUUID();
        UUID id;
        try (var first = open(remote, store, true)) {
            id = first.control.prepare(ADMIN, GROUP, B, "prepare").operation().id().value();
            await(first.control, id, view -> view.phase() == TransferStage.Phase.PREPARED);
            first.control.execute(ADMIN, id, "execute");
            var result = await(first.control, id, view -> view.operation().status().terminal()
                    && view.reason() != TransferReason.PREPARING);
            assertEquals(TransferStage.Result.UNKNOWN_OUTCOME, result.result());
            assertEquals("BLOCKED", result.retryAdmission());
            // Wait for the finite cleanup task to leave before closing/reopening.
        }
        int requestsBeforeRestart = remote.requests.get();
        try (var reopened = open(remote, store, false)) {
            assertEquals(requestsBeforeRestart, remote.requests.get(), "startup sends no RPC");
            assertEquals("BLOCKED", reopened.control.get(ADMIN, id).retryAdmission());
            reopened.control.execute(ADMIN, id, "different-execute");
            assertEquals(1, remote.starts.get());
            assertThrows(RuntimeException.class, () -> reopened.control.prepare(ADMIN, GROUP, C, "next"));
            reopened.control.recover(ADMIN, id, TransferRecovery.Mode.CHECK, "check");
            var checked = await(reopened.control, id, view -> view.recovery() != null
                    && view.recovery().state() == TransferRecovery.State.FINISHED);
            assertEquals("BLOCKED", checked.retryAdmission());
            assertEquals(0, remote.revalidations.get());
            assertThrows(AuthorizationFailure.class, () -> reopened.control.recover(principal(Role.OPERATOR),
                    id, TransferRecovery.Mode.REVALIDATE_TERM, "manual", Long.valueOf(checked.operationRevision())));
            assertThrows(TransferControlFailure.class, () -> reopened.control.recover(ADMIN, id,
                    TransferRecovery.Mode.REVALIDATE_TERM, "manual", 1L));
            reopened.control.recover(ADMIN, id, TransferRecovery.Mode.REVALIDATE_TERM,
                    "manual", Long.valueOf(checked.operationRevision()));
            var recovered = await(reopened.control, id, view -> "ALLOWED".equals(view.retryAdmission()));
            assertEquals(TransferStage.Result.UNKNOWN_OUTCOME, recovered.result());
            assertEquals(LeadershipTransferIntent.Resolution.TERM_FENCED, recovered.resolution());
            assertEquals(1, remote.revalidations.get());
            reopened.control.recover(ADMIN, id, TransferRecovery.Mode.REVALIDATE_TERM,
                    "late-manual", Long.valueOf(checked.operationRevision()));
            assertEquals(1, remote.revalidations.get());
            assertTrue(reopened.control.history(ADMIN, id).recovered());
        }
    }

    @Test
    void cancelsPreparedIntentWithoutStartAndDurableFailurePreventsNetworkSend() throws Exception {
        var remote = new Remote();
        try (var fixture = open(remote, UUID.randomUUID(), true)) {
            UUID cancelled = fixture.control.prepare(ADMIN, GROUP, B, "cancel").operation().id().value();
            await(fixture.control, cancelled, view -> view.phase() == TransferStage.Phase.PREPARED);
            fixture.control.cancel(ADMIN, cancelled);
            await(fixture.control, cancelled, view -> "ALLOWED".equals(view.retryAdmission()));
            fixture.control.execute(ADMIN, cancelled, "too-late");
            assertEquals(0, remote.starts.get());
            UUID pending = fixture.control.prepare(ADMIN, GROUP, B, "fail-disk").operation().id().value();
            await(fixture.control, pending, view -> view.phase() == TransferStage.Phase.PREPARED);
            Files.createDirectory(directory.resolve("leadership-transfers.bin.tmp"));
            assertThrows(RuntimeException.class, () -> fixture.control.execute(ADMIN, pending, "execute"));
            assertEquals(0, remote.starts.get());
        }
    }

    @Test
    void alreadyLeaderRequiresQuorumAndProducesNoTicket() throws Exception {
        var remote = new Remote();
        try (var fixture = open(remote, UUID.randomUUID(), true)) {
            UUID id = fixture.control.prepare(ADMIN, GROUP, A, "already").operation().id().value();
            var result = await(fixture.control, id, view -> view.operation().status().terminal());
            assertEquals(TransferStage.Result.ALREADY_LEADER, result.result());
            assertNull(result.sourceTerm());
            assertEquals(0, remote.starts.get());
            assertEquals(0, remote.prepares.get());
        }
    }

    @Test
    void viewCannotCombineAnOldUnresolvedIntentWithReleasedAdmission() throws Exception {
        var remote = new Remote();
        try (var fixture = open(remote, UUID.randomUUID(), true);
             var reader = io.hyperraft.tools.concurrent.BoundedExecutorFactory.INSTANCE.create(
                     new io.hyperraft.tools.concurrent.ExecutorSpec("leadership-view-test", 1, 1,
                             io.hyperraft.tools.concurrent.ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT))) {
            var ledgerField = LeadershipControl.class.getDeclaredField("ledger");
            ledgerField.setAccessible(true);
            var ledger = (LeadershipTransferLedger) ledgerField.get(fixture.control);
            var workField = LeadershipControl.class.getDeclaredField("work");
            workField.setAccessible(true);
            var work = (LeadershipWork) workField.get(fixture.control);
            var projection = LeadershipControl.class.getDeclaredMethod("view", ControlPrincipal.class, UUID.class);
            projection.setAccessible(true);
            UUID id = ledger.admit(CLUSTER, GROUP, B, "admin", "view-race", null, null)
                    .identity().operationId();
            var reading = new java.util.concurrent.atomic.AtomicReference<Thread>();
            java.util.concurrent.Future<LeadershipTransferView> pending;
            // Pause the real projection at activity sampling, after its intent read.
            synchronized (work) {
                pending = reader.executor().submit(() -> {
                    reading.set(Thread.currentThread());
                    return (LeadershipTransferView) projection.invoke(fixture.control, ADMIN, id);
                });
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                boolean atActivityRead = false;
                while (!atActivityRead && System.nanoTime() < deadline) {
                    Thread thread = reading.get();
                    atActivityRead = thread != null && java.util.Arrays.stream(thread.getStackTrace())
                            .anyMatch(frame -> frame.getClassName().equals(LeadershipWork.class.getName())
                                    && frame.getMethodName().equals("active"));
                    if (!atActivityRead) {
                        Thread.sleep(1);
                    }
                }
                assertTrue(atActivityRead, "view must reach the controlled publication boundary");
                ledger.update(id, before -> LeadershipCompletion.resolved(before.finish(
                        TransferStage.Result.REJECTED, TransferReason.TICKET_EXPIRED)));
            }
            var beforeRelease = pending.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(LeadershipTransferIntent.Resolution.UNRESOLVED, beforeRelease.resolution());
            assertEquals("BLOCKED", beforeRelease.retryAdmission());
            var afterRelease = fixture.control.get(ADMIN, id);
            assertEquals(LeadershipTransferIntent.Resolution.RETIRED, afterRelease.resolution());
            assertEquals("ALLOWED", afterRelease.retryAdmission());
            assertEquals(0, remote.starts.get());
        }
    }

    private Fixture open(Remote remote, UUID store, boolean initialize) {
        var authorization = new AuthorizationPolicy();
        var reservations = new GovernanceReservations();
        var workers = new OperationCoordinator(authorization, ignored -> {}, 2, 8, 32);
        var control = new LeadershipControl(CLUSTER,
                new LeadershipTransferJournal(directory, CLUSTER, store, initialize),
                reservations, workers, remote, authorization, ignored -> {}, 6);
        return new Fixture(control, workers);
    }

    private static ControlPrincipal principal(Role role) {
        return new ControlPrincipal(role.name(),
                Set.of(new RoleAssignment(role, new ControlResource.Cluster(CLUSTER))));
    }

    private static LeadershipTransferView await(LeadershipControl control, UUID id,
                                                 Predicate<LeadershipTransferView> condition) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(12).toNanos();
        LeadershipTransferView last;
        do {
            last = control.get(ADMIN, id);
            if (condition.test(last)) {
                return last;
            }
            Thread.sleep(10);
        } while (System.nanoTime() < deadline);
        fail("operation did not settle: " + last);
        return last;
    }

    private record Fixture(LeadershipControl control, OperationCoordinator workers) implements AutoCloseable {
        @Override
        public void close() {
            control.close();
            workers.close();
        }
    }

    private static final class Remote implements LeadershipAdministration {
        private final Map<NodeId, ReplicaIncarnation> incarnations = Map.of(
                A, ReplicaIncarnation.fresh(), B, ReplicaIncarnation.fresh(), C, ReplicaIncarnation.fresh());
        private final Map<TransferTicket, TransferReceipt> receipts = new ConcurrentHashMap<>();
        private final AtomicInteger requests = new AtomicInteger();
        private final AtomicInteger starts = new AtomicInteger();
        private final AtomicInteger prepares = new AtomicInteger();
        private final AtomicInteger revalidations = new AtomicInteger();
        private volatile NodeId leader = A;
        private volatile long term = 42;
        private volatile boolean loseStart;
        private volatile boolean targetOffline;

        @Override
        public Set<NodeId> nodes() {
            return incarnations.keySet();
        }

        @Override
        public AdminReplicaState state(NodeId node, GroupId group, Duration timeout) {
            available(node);
            return new AdminReplicaState(1, CLUSTER.value(), group.value(), node.value(),
                    incarnations.get(node).value(), 1, Instant.now().toString(), 0,
                    leader.equals(node) ? AdminReplicaState.Role.LEADER : AdminReplicaState.Role.FOLLOWER,
                    AdminReplicaState.Lifecycle.RUNNING, term, leader.value(),
                    new AdminReplicaState.Membership("STABLE", 5, "a".repeat(64), true,
                            List.of("a", "b", "c"), List.of()),
                    new AdminReplicaState.Election(AdminReplicaState.ElectionPhase.NONE, null, null, null),
                    new AdminReplicaState.Replication(AdminReplicaState.ReplicationPhase.UNKNOWN, "UNKNOWN",
                            leader.value(), term, 10, 10, Map.of(), Map.of(),
                            AdminReplicaState.Durability.SYNC_CONFIRMED), null,
                    AdminReplicaState.Readiness.READY, "READY");
        }

        @Override
        public AdminCapabilities capabilities(NodeId node, GroupId group, Duration timeout) {
            available(node);
            return new AdminCapabilities(1, node.value(), Map.of(
                    "transfer-ticket-v1", AdminCapabilities.Support.SUPPORTED,
                    "transfer-retirement-v1", AdminCapabilities.Support.SUPPORTED,
                    "leadership-confirmation-v1", AdminCapabilities.Support.SUPPORTED,
                    "leadership-revalidation-v1", AdminCapabilities.Support.SUPPORTED));
        }

        @Override
        public AdminPayload request(NodeId node, GroupId group, AdminTransferCommand command, Duration timeout) {
            requests.incrementAndGet();
            available(node);
            return switch (command) {
                case AdminTransferCommand.Confirm confirm -> {
                    if (!node.equals(leader)) {
                        throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
                    }
                    yield new AdminTransferPayload.Confirmed(new LeadershipConfirmation(CLUSTER, group, node,
                            incarnations.get(node), term, 5, "a".repeat(64), 10, confirm.nonce()));
                }
                case AdminTransferCommand.Prepare prepare -> {
                    int sequence = prepares.incrementAndGet();
                    yield new AdminTransferPayload.Prepared(ticket(prepare.intent(), node, sequence));
                }
                case AdminTransferCommand.Start start -> {
                    starts.incrementAndGet();
                    if (loseStart) {
                        targetOffline = true;
                        throw new TransferControlFailure(TransferReason.UNKNOWN_OUTCOME);
                    }
                    leader = start.ticket().targetNodeId();
                    term++;
                    yield observed(start.ticket());
                }
                case AdminTransferCommand.RetireSource retire -> {
                    var receipt = new TransferReceipt(retire.ticket(), retire.recoveryAttemptId(), retire.nonce(),
                            starts.get() == 0 ? TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER
                                    : TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE);
                    receipts.put(retire.ticket(), receipt);
                    yield new AdminTransferPayload.Retired(receipt);
                }
                case AdminTransferCommand.RetireTarget retire -> new AdminTransferPayload.Retired(
                        new TransferReceipt(retire.ticket(), retire.recoveryAttemptId(), retire.nonce(),
                                TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED));
                case AdminTransferCommand.Inspect inspect -> observed(inspect.ticket());
                case AdminTransferCommand.InstallProof install -> observed(install.proof().ticket());
                case AdminTransferCommand.PrepareRevalidation prepare -> {
                    var intent = new TransferIntent(prepare.original().operationId(), node, incarnations.get(node),
                            TransferIntent.digest(CLUSTER, group, node, TransferPurpose.REVALIDATE_TERM),
                            TransferPurpose.REVALIDATE_TERM, prepare.recoveryAttemptId());
                    yield new AdminTransferPayload.Prepared(ticket(intent, node, prepares.incrementAndGet()));
                }
                case AdminTransferCommand.Revalidate revalidate -> {
                    revalidations.incrementAndGet();
                    term++;
                    yield observed(revalidate.ticket());
                }
            };
        }

        private TransferTicket ticket(TransferIntent intent, NodeId source, long sequence) {
            return new TransferTicket(intent.operationId(), CLUSTER, GROUP, source, incarnations.get(source),
                    term, sequence, intent.targetNodeId(), intent.targetIncarnation(), 5, "a".repeat(64),
                    intent.inputDigest(), intent.purpose(), intent.recoveryAttemptId());
        }

        private AdminTransferPayload.Observed observed(TransferTicket ticket) {
            return new AdminTransferPayload.Observed(new TransferObservation(ticket,
                    TransferObservation.Phase.UNKNOWN, TransferObservation.Reason.OBSERVED,
                    null, receipts.get(ticket)));
        }

        private void available(NodeId node) {
            if (targetOffline && node.equals(B)) {
                throw new TransferControlFailure(TransferReason.TARGET_UNAVAILABLE);
            }
        }
    }
}
