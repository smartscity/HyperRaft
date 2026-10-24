package io.hyperraft.control.leadership;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.node.ControlMetadataFailure;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferTicket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LeadershipTransferJournalTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId TARGET = new NodeId("target");
    @TempDir Path directory;

    @Test
    void persistsSendIntentAndProofWithoutRewritingUnknownOutcome() throws Exception {
        UUID storeId = UUID.randomUUID();
        var journal = open(storeId, true);
        var initial = initial();
        journal.admit(initial);
        var ticket = ticket(initial);
        journal.update(initial.identity().operationId(), record -> record.prepared(ticket));
        journal.update(initial.identity().operationId(), record -> record.execute("b".repeat(64)));

        var reopened = open(storeId, false);
        var admitted = reopened.get(initial.identity().operationId());
        assertEquals(TransferStage.SendState.SEND_INTENT, admitted.stage().sendState());
        assertFalse(admitted.released());
        assertEquals(ticket, admitted.stage().ticket());
        assertThrows(IllegalArgumentException.class, () -> reopened.update(
                initial.identity().operationId(), record -> initial));
        assertThrows(IllegalStateException.class, () -> reopened.update(
                initial.identity().operationId(), record -> record.execute("c".repeat(64))));
        reopened.update(initial.identity().operationId(), record -> record.finish(
                TransferStage.Result.UNKNOWN_OUTCOME, TransferReason.CONTROL_RESTARTED));

        var receipt = new TransferReceipt(ticket, UUID.randomUUID(), UUID.randomUUID(),
                TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER);
        reopened.update(initial.identity().operationId(), record -> record.toBuilder()
                .fence(record.fence().withSource(receipt, ticket))
                .resolution(LeadershipTransferIntent.Resolution.RETIRED).build());
        var finalRecord = open(storeId, false).get(initial.identity().operationId());
        assertTrue(finalRecord.released());
        assertEquals(TransferStage.Result.UNKNOWN_OUTCOME,
                ((TransferStage.Finished) finalRecord.stage()).result());
        assertNotNull(finalRecord.fence().proof(ticket));
        assertEquals(receipt.nonce(), finalRecord.fence().source().nonce());
        assertThrows(IllegalArgumentException.class, () -> reopened.update(
                initial.identity().operationId(), record -> record.toBuilder()
                        .stage(new TransferStage.Prepared(ticket)).build()));
    }

    @Test
    void rejectsMissingCorruptOrWrongStoreInsteadOfInitializingEmpty() throws Exception {
        UUID storeId = UUID.randomUUID();
        assertThrows(ControlMetadataFailure.class, () -> open(storeId, false));
        var journal = open(storeId, true);
        journal.admit(initial());
        assertThrows(ControlMetadataFailure.class, () -> open(UUID.randomUUID(), false));
        Path image = directory.resolve("leadership-transfers.bin");
        byte[] saved = Files.readAllBytes(image);
        byte[] corrupt = saved.clone();
        corrupt[corrupt.length / 2] ^= 1;
        Files.write(image, corrupt);
        assertThrows(ControlMetadataFailure.class, () -> open(storeId, true));
        Files.write(image, saved);
        Files.delete(directory.resolve("leadership-transfer-store.bin"));
        assertThrows(ControlMetadataFailure.class, () -> open(storeId, true));
        // Initialization cannot be used to overwrite a journal that has admitted work.
        assertArrayEquals(saved, Files.readAllBytes(image));
    }

    @Test
    void publicationFailurePoisonsAdmissionAndRetainsThePreviousDurableImage() throws Exception {
        UUID storeId = UUID.randomUUID();
        var journal = open(storeId, true);
        var initial = initial();
        journal.admit(initial);
        Files.createDirectory(directory.resolve("leadership-transfers.bin.tmp"));
        assertThrows(ControlMetadataFailure.class, () -> journal.update(
                initial.identity().operationId(), record -> record.prepared(ticket(initial))));
        assertThrows(ControlMetadataFailure.class, journal::records);
        Files.delete(directory.resolve("leadership-transfers.bin.tmp"));
        assertInstanceOf(TransferStage.Preparing.class,
                open(storeId, false).get(initial.identity().operationId()).stage());
    }

    @Test
    void cannotReleaseUnprovedSendOrBypassPreparedPublication() {
        var journal = open(UUID.randomUUID(), true);
        var initial = initial();
        var ticket = ticket(initial);
        journal.admit(initial);
        assertThrows(IllegalArgumentException.class, () -> journal.update(initial.identity().operationId(),
                record -> record.toBuilder().stage(
                        new TransferStage.Executing(ticket, "b".repeat(64),
                                TransferStage.SendState.SEND_INTENT, TransferStage.Phase.CATCHING_UP)).build()));
        journal.update(initial.identity().operationId(), record -> record.prepared(ticket));
        journal.update(initial.identity().operationId(), record -> record.execute("b".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> journal.update(initial.identity().operationId(),
                record -> record.finish(TransferStage.Result.UNKNOWN_OUTCOME, TransferReason.NEEDS_RECOVERY)
                        .toBuilder().resolution(LeadershipTransferIntent.Resolution.RETIRED).build()));
        assertThrows(ControlFailure.class, () -> journal.admit(initial()));
    }

    @Test
    void reservedProofSpaceSurvivesAFullSizeFutureLeaderIdentityAndTwoUnresolvedTickets() {
        UUID store = UUID.randomUUID();
        var journal = open(store, true);
        var initial = initial();
        var ticket = ticket(initial);
        TransferRecordCapacity.require(initial, ticket);
        UUID id = initial.identity().operationId();
        UUID recoveryId = UUID.randomUUID();
        var recoveryTicket = new TransferTicket(id, CLUSTER, GROUP, ticket.sourceNodeId(),
                ticket.sourceIncarnation(), ticket.sourceTerm(), 2,
                ticket.sourceNodeId(), ticket.sourceIncarnation(), ticket.configurationLogIndex(),
                ticket.configurationDigest(), TransferIntent.digest(CLUSTER, GROUP, ticket.sourceNodeId(),
                TransferPurpose.REVALIDATE_TERM), TransferPurpose.REVALIDATE_TERM, recoveryId);
        journal.admit(initial);
        journal.update(id, record -> record.prepared(ticket));
        journal.update(id, record -> record.execute("b".repeat(64)));
        journal.update(id, record -> record.finish(TransferStage.Result.UNKNOWN_OUTCOME, TransferReason.UNKNOWN_OUTCOME));
        var attempt = new TransferRecovery.Attempt(recoveryId, "c".repeat(64),
                TransferRecovery.Mode.REVALIDATE_TERM, TransferRecovery.State.FINISHED,
                Instant.now().toString(), 1000, TransferReason.TERM_FENCED);
        journal.update(id, record -> record.toBuilder().recovery(new TransferRecovery(
                new TransferRecovery.Election(recoveryTicket, TransferStage.SendState.NOT_SENT,
                        TransferFence.empty()), attempt, 1)).build());
        journal.update(id, record -> record.toBuilder().recovery(new TransferRecovery(
                record.recovery().election().sendIntent(), attempt, 1)).build());
        var confirmation = new io.hyperraft.core.leadership.LeadershipConfirmation(CLUSTER, GROUP,
                new NodeId("\\".repeat(1024)), ReplicaIncarnation.fresh(), 8, 5, "a".repeat(64),
                Long.MAX_VALUE, UUID.randomUUID());
        journal.update(id, record -> record.toBuilder().fence(record.fence().withConfirmation(confirmation))
                .resolution(LeadershipTransferIntent.Resolution.TERM_FENCED).build());
        var reopened = open(store, false).get(id);
        assertTrue(reopened.released());
        assertTrue(reopened.recovery().fenced(reopened.fence().confirmation()));
        assertNull(reopened.recovery().election().fence().confirmation(), "quorum proof is stored once");
    }

    private LeadershipTransferJournal open(UUID storeId, boolean initialize) {
        return new LeadershipTransferJournal(directory, CLUSTER, storeId, initialize);
    }

    private static LeadershipTransferIntent initial() {
        String now = Instant.now().toString();
        var identity = TransferIdentity.builder().operationId(UUID.randomUUID())
                .clusterId(CLUSTER).groupId(GROUP).target(TARGET).principalId("operator")
                .prepareKeyHash("a".repeat(64)).inputDigest(
                        TransferIntent.digest(CLUSTER, GROUP, TARGET, TransferPurpose.TRANSFER))
                .submittedAt(now).processIncarnation(UUID.randomUUID()).build();
        return LeadershipTransferIntent.builder().identity(identity).stage(new TransferStage.Preparing())
                .fence(TransferFence.empty()).resolution(LeadershipTransferIntent.Resolution.UNRESOLVED)
                .recovery(TransferRecovery.empty()).revision(1).elapsedMillis(0).updatedAt(now).build();
    }

    private static TransferTicket ticket(LeadershipTransferIntent record) {
        return new TransferTicket(record.identity().operationId(), CLUSTER, GROUP,
                new NodeId("source"), ReplicaIncarnation.fresh(), 7, 1, TARGET,
                ReplicaIncarnation.fresh(), 5, "a".repeat(64),
                record.identity().inputDigest(), TransferPurpose.TRANSFER, null);
    }
}
