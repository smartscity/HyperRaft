package io.hyperraft.control.rebalance.plan;

import static io.hyperraft.control.rebalance.plan.RebalancePlanFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32C;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RebalancePlanStoreTest {
    @TempDir Path directory;
    private final ClusterId cluster = new ClusterId("c1");
    private final UUID authority = UUID.randomUUID();
    private final ControlResource.Group group = new ControlResource.Group(cluster, new GroupId("g1"));

    @Test
    void persistedConflictExplainsRejectionAndRedactsUnselectedGroupFacts() {
        var store = open(true, new GovernanceReservations(), 100);
        var saved = store.create(plan(100), hash("conflict-preview"), hash("conflict-request"), 100);
        var operation = store.admit(saved.planId(), RebalancePlanCodec.digest(saved), 1, "admin", hash("conflict-execute"), 110);
        var conflict = new RebalanceConflict(RebalanceConflict.Kind.GROUP, "g1", "configurationLogIndex",
                "9007199254740999", "9007199254741001");
        store.update(operation.operationId(), operation.revision(), value -> value.toBuilder()
                .conflict(conflict).reason("REPLAN_REQUIRED").status(RebalanceExecutionIntent.Status.REPLAN_REQUIRED)
                .guardedGroup(null).attempt(value.attempt().finish(1)).build());
        assertEquals(conflict, open(false, new GovernanceReservations(), 120).operation(operation.operationId()).conflict());
        var hidden = conflict.forScope(List.of("another-group"));
        assertEquals(RebalanceConflict.Kind.INVENTORY, hidden.kind());
        assertEquals("unselected-dependency", hidden.resource());
        assertNotEquals(conflict.expected(), hidden.expected());
        assertNotEquals(hidden.expected(), hidden.actual());
    }

    @Test
    void preservesCanonicalIdentityLongPrecisionAndSignedPredictions() throws Exception {
        var plan = plan(100);
        var blob = new RebalancePlanStore.PlanBlob(plan, RebalancePlanCodec.digest(plan));
        byte[] encoded = RebalancePlanCodec.encode(blob, RebalancePlanCodec.PLAN_MAGIC, RebalancePlanCodec.MAX_PLAN);
        String json = new String(encoded, 12, encoded.length - 16, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"9007199254740999\""));
        assertTrue(json.contains("\"voterDelta\":\"-1\""));
        var restored = RebalancePlanCodec.decode(encoded, RebalancePlanCodec.PLAN_MAGIC,
                RebalancePlanCodec.MAX_PLAN, RebalancePlanStore.PlanBlob.class);
        assertEquals(blob, restored);
        byte[] tampered = envelope(json.replace("\"9007199254740999\"", "9007199254740999"));
        assertThrows(IOException.class, () -> RebalancePlanCodec.decode(tampered,
                RebalancePlanCodec.PLAN_MAGIC, RebalancePlanCodec.MAX_PLAN, RebalancePlanStore.PlanBlob.class));
        assertThrows(IOException.class, () -> RebalancePlanCodec.decode(
                envelope(json.replace("\"n2\",\"n3\",\"n4\"", "\"n3\",\"n2\",\"n4\"")),
                RebalancePlanCodec.PLAN_MAGIC, RebalancePlanCodec.MAX_PLAN, RebalancePlanStore.PlanBlob.class));
        encoded[20] ^= 1;
        assertThrows(IOException.class, () -> RebalancePlanCodec.decode(encoded,
                RebalancePlanCodec.PLAN_MAGIC, RebalancePlanCodec.MAX_PLAN, RebalancePlanStore.PlanBlob.class));
    }

    @Test
    void bindsOnceAcrossKeysPrincipalsExpiryAndRestart() {
        var guards = new GovernanceReservations();
        var store = open(true, guards, 100);
        var plan = store.create(plan(100), hash("create"), hash("request"), 100);
        assertSame(plan, store.existing("admin", hash("create"), hash("request")));
        assertThrows(RebalancePlanFailure.class, () -> store.existing("admin", hash("create"), hash("different")));
        var first = store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1, "admin", hash("execute"), 110);
        assertEquals(new OperationId(first.operationId()), guards.holder(group));
        assertEquals(first, store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1,
                "another", hash("another-key"), plan.expiresAt() + 1));
        var restoredGuards = new GovernanceReservations();
        var reopened = open(false, restoredGuards, 120);
        var interrupted = reopened.operation(first.operationId());
        assertEquals(RebalanceExecutionIntent.Status.INDETERMINATE, interrupted.status());
        assertTrue(interrupted.attempt().finished());
        assertEquals(first.revision() + 1, interrupted.revision());
        assertEquals(new OperationId(first.operationId()), restoredGuards.holder(group));
        assertEquals(interrupted, reopened.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1,
                "another", hash("different-again"), plan.expiresAt() + 1));
        assertThrows(RebalancePlanFailure.class, () -> reopened.update(first.operationId(), 1, value -> value));
        assertThrows(ControlMetadataFailure.class, () -> new RebalancePlanStore(
                directory, cluster, UUID.randomUUID(), true, new GovernanceReservations(), 130));
    }

    @Test
    void sendIntentSurvivesRestartAndCannotBecomeUnsentOrBeReleased() {
        var store = open(true, new GovernanceReservations(), 100);
        var plan = store.create(plan(100), hash("create"), hash("request"), 100);
        var operation = store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1, "admin", hash("execute"), 110);
        var baseline = plan.dependencies().groups().getFirst();
        var intent = new AdminStepIntent(authority, operation.operationId(), UUID.randomUUID(), cluster,
                new GroupId("g1"), new NodeId("n1"), UUID.randomUUID(),
                new AdminStepVersions.Membership(5, baseline.configurationLogIndex(),
                        baseline.membershipDigest(), null),
                new AdminStepInput.Membership(AdminStepInput.Change.REMOVE_LEARNER, new NodeId("n5"), null, false));
        var preparing = new RebalanceStep.Preparing(intent);
        operation = store.update(operation.operationId(), operation.revision(),
                value -> value.toBuilder().stage(new RebalanceStage.Admin(preparing)).build());
        var prepared = preparing.prepared(AdminStepTicket.issued(intent, 1));
        operation = store.update(operation.operationId(), operation.revision(),
                value -> value.toBuilder().stage(new RebalanceStage.Admin(prepared)).build());
        operation = store.update(operation.operationId(), operation.revision(),
                value -> value.toBuilder().stage(new RebalanceStage.Admin(prepared.consume())).build());
        var reopened = open(false, new GovernanceReservations(), 120);
        var current = reopened.operation(operation.operationId());
        assertTrue(((RebalanceStage.Admin) current.stage()).step().mayHaveBeenSent());
        assertThrows(IllegalArgumentException.class, () -> reopened.update(current.operationId(), current.revision(),
                value -> value.toBuilder().stage(new RebalanceStage.Admin(prepared)).build()));
        assertThrows(IllegalArgumentException.class, () -> reopened.update(current.operationId(), current.revision(),
                value -> value.toBuilder().status(RebalanceExecutionIntent.Status.CLOSED)
                        .guardedGroup(null).stage(new RebalanceStage.Ready()).build()));
        assertEquals(current, reopened.operation(current.operationId()));
    }

    @Test
    void trustedUnsentHistoryCanCloseWithoutWaitingForLostPrepareOwner() {
        var guards = new GovernanceReservations();
        var store = open(true, guards, 100);
        var plan = store.create(plan(100), hash("create"), hash("request"), 100);
        var operation = store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1, "admin", hash("execute"), 110);
        var closed = store.update(operation.operationId(), operation.revision(), value -> value.toBuilder()
                .attempt(value.attempt().finish(10)).status(RebalanceExecutionIntent.Status.CLOSED)
                .reason("CANCELLED_BEFORE_SEND").guardedGroup(null).updatedAt(120).build());
        assertTrue(closed.released());
        assertNull(guards.holder(group));
        assertEquals(closed, open(false, new GovernanceReservations(), 130).operation(closed.operationId()));
    }

    @Test
    void missingOrCorruptedAuthorityCannotBeReinitializedAndOrphanBlobNeverExecutes() throws Exception {
        var store = open(true, new GovernanceReservations(), 100);
        var plan = store.create(plan(100), hash("create"), hash("request"), 100);
        UUID orphan = UUID.randomUUID();
        Files.writeString(directory.resolve("rebalance-plans").resolve(orphan + ".bin"), "unpublished");
        var reopened = open(false, new GovernanceReservations(), 110);
        assertFalse(Files.exists(directory.resolve("rebalance-plans").resolve(orphan + ".bin")));
        assertThrows(RebalancePlanFailure.class, () -> reopened.plan(orphan));
        Files.delete(directory.resolve("rebalance-store.manifest"));
        assertThrows(ControlMetadataFailure.class, () -> open(true, new GovernanceReservations(), 120));
        // A referenced blob is authoritative, so it must not be silently discarded.
        Path other = Files.createDirectory(directory.resolve("other"));
        var second = new RebalancePlanStore(other, cluster, authority, true, new GovernanceReservations(), 100);
        second.create(plan, hash("create"), hash("request"), 100);
        Files.delete(other.resolve("rebalance-plans").resolve(plan.planId() + ".bin"));
        assertThrows(ControlMetadataFailure.class, () -> new RebalancePlanStore(
                other, cluster, authority, true, new GovernanceReservations(), 120));
    }

    @Test
    void ambiguousRootPublicationRetainsVerifiedReadAndPoisonsNewGovernance() throws Exception {
        var guards = new GovernanceReservations();
        var store = open(true, guards, 100);
        var plan = store.create(plan(100), hash("create"), hash("request"), 100);
        var operation = store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1, "admin", hash("execute"), 110);
        Path state = directory.resolve("rebalance-state.bin");
        Files.move(state, directory.resolve("saved-state.bin"));
        Files.createDirectory(state);
        assertThrows(ControlMetadataFailure.class, () -> store.update(operation.operationId(), operation.revision(),
                value -> value.toBuilder().reason("READ_OBSERVATION").build()));
        assertFalse(store.ready());
        assertEquals(operation, store.operation(operation.operationId()));
        assertThrows(ControlMetadataFailure.class, () -> store.admit(plan.planId(),
                RebalancePlanCodec.digest(plan), 1, "admin", hash("again"), 120));
        assertThrows(ControlMetadataFailure.class, () -> guards.holder(group));
    }

    @Test
    void previewPublicationFailureAlsoClosesSharedGovernance() throws Exception {
        var guards = new GovernanceReservations();
        var store = open(true, guards, 100);
        Path state = directory.resolve("rebalance-state.bin");
        Files.move(state, directory.resolve("saved-state.bin"));
        Files.createDirectory(state);
        assertThrows(ControlMetadataFailure.class,
                () -> store.create(plan(100), hash("preview"), hash("request"), 100));
        assertThrows(ControlMetadataFailure.class,
                () -> guards.holdTransient(java.util.Set.of(group), OperationId.create()));
        assertFalse(store.ready());
    }

    private RebalancePlanStore open(boolean initialize, GovernanceReservations guards, long now) {
        return new RebalancePlanStore(directory, cluster, authority, initialize, guards, now);
    }

    private static byte[] envelope(String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        ByteBuffer result = ByteBuffer.allocate(body.length + 16);
        result.putInt(RebalancePlanCodec.PLAN_MAGIC).putInt(1).putInt(body.length).put(body);
        CRC32C crc = new CRC32C();
        crc.update(result.array(), 0, result.position());
        result.putInt((int) crc.getValue());
        return result.array();
    }
}
