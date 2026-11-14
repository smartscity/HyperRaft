package io.hyperraft.runtime.replica.transfer;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferGatesTest {
    private final ReplicaIdentity source = identity("a");
    private final ReplicaIdentity target = identity("b");

    @Test
    void retirementBeforeStartRejectsLateStartWithoutWaitingForTarget() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        var receipt = slot.retire(ticket, UUID.randomUUID(), UUID.randomUUID());
        assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER, receipt.kind());
        assertEquals(receipt, slot.inspect(ticket, 1).retirement());
        assertFalse(slot.blocked());
        assertThrows(TransferFailure.class, () -> slot.start(ticket, 1, 100));
        assertFalse(slot.claimTrigger(ticket, 2));
        var next = slot.prepare(intent(), confirmation(42), 3, 100);
        assertTrue(next.sequence() > ticket.sequence());
        assertThrows(TransferFailure.class, () -> slot.start(ticket, 4, 100));
        assertEquals(TransferReceipt.Kind.RETIRED_UNKNOWN_HISTORY,
                slot.retire(ticket, UUID.randomUUID(), UUID.randomUUID()).kind());
    }

    @Test
    void dispatchIsSingleAndTimeoutCannotReleaseAnUnprovedTrigger() {
        var slot = new SourceTransferSlot(source);
        var intent = intent();
        var ticket = slot.prepare(intent, confirmation(42), 0, 100);
        assertEquals(ticket, slot.prepare(intent, confirmation(42), 1, 1000));
        slot.start(ticket, 2, 100);
        slot.start(ticket, 3, 900);
        assertEquals(100L, slot.barrier(ticket));
        assertTrue(slot.claimTrigger(ticket, 4));
        assertFalse(slot.claimTrigger(ticket, 5));
        slot.expire(101);
        assertTrue(slot.blocked());
        assertThrows(TransferFailure.class, () -> slot.prepare(intent(), confirmation(42), 102, 100));
        assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE,
                slot.retire(ticket, UUID.randomUUID(), UUID.randomUUID()).kind());
        slot.install(new TransferRetirementProof(ticket, null, null, confirmation(43)));
        assertFalse(slot.blocked());
        assertFalse(slot.claimTrigger(ticket, 103));
    }

    @Test
    void targetRetirementIsIdempotentAndRejectsDelayedTrigger() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        var gate = new TargetTransferGate(target);
        var attempt = UUID.randomUUID();
        var nonce = UUID.randomUUID();
        assertEquals(TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED,
                gate.retire(ticket, attempt, nonce, 42, source.nodeId()).kind());
        assertEquals(nonce, gate.inspect(ticket).retirement().nonce());
        assertThrows(TransferFailure.class, () -> gate.consume(ticket, 42, source.nodeId()));
        assertEquals(TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED,
                gate.retire(ticket, attempt, nonce, 42, source.nodeId()).kind());
    }

    @Test
    void startBudgetCanShortenButNeverRenewThePreparedDeadline() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        slot.start(ticket, 5, 100, 10);
        slot.start(ticket, 6, 999, 1000);
        assertFalse(slot.claimTrigger(ticket, 16));
        assertFalse(slot.blocked());
        assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER,
                slot.retire(ticket, UUID.randomUUID(), UUID.randomUUID()).kind());
    }

    @Test
    void consumedTargetAndChangedIncarnationNeverClaimNotConsumed() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        var gate = new TargetTransferGate(target);
        gate.consume(ticket, 42, source.nodeId());
        assertEquals(TransferFailure.Reason.TRIGGER_CONSUMED,
                assertThrows(TransferFailure.class,
                        () -> gate.consume(ticket, 42, source.nodeId())).reason());
        assertEquals(TransferReceipt.Kind.TARGET_CONSUMED,
                gate.retire(ticket, UUID.randomUUID(), UUID.randomUUID(), 43, null).kind());
        var restarted = new TargetTransferGate(identity("b"));
        assertEquals(TransferReceipt.Kind.TARGET_INSTANCE_CHANGED,
                restarted.retire(ticket, UUID.randomUUID(), UUID.randomUUID(), 43, null).kind());
        assertThrows(TransferFailure.class, () -> restarted.consume(ticket, 42, source.nodeId()));
    }

    @Test
    void recoveryRequiresOneUnresolvedTriggerAndRemainsSingle() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        var recovery = new TransferIntent(ticket.operationId(), source.nodeId(), source.incarnation(),
                TransferIntent.digest(source.clusterId(), source.groupId(), source.nodeId(),
                        TransferPurpose.REVALIDATE_TERM), TransferPurpose.REVALIDATE_TERM, UUID.randomUUID());
        assertThrows(TransferFailure.class,
                () -> slot.prepareRecovery(ticket, recovery, confirmation(42), 1, 100));
        slot.start(ticket, 2, 100);
        assertTrue(slot.claimTrigger(ticket, 3));
        var recoveryTicket = slot.prepareRecovery(ticket, recovery, confirmation(42), 4, 100);
        assertEquals(recoveryTicket,
                slot.prepareRecovery(ticket, recovery, confirmation(42), 5, 1000));
        slot.start(recoveryTicket, 6, 100);
        assertTrue(slot.claimTrigger(recoveryTicket, 7));
        assertFalse(slot.claimTrigger(recoveryTicket, 8));
        slot.install(new TransferRetirementProof(ticket, null, null, confirmation(43)));
        assertTrue(slot.blocked());
        slot.install(new TransferRetirementProof(recoveryTicket, null, null, confirmation(43)));
        assertFalse(slot.blocked());
    }

    @Test
    void receiptPairsMustReferToOneTicketAndCanSurviveLostRecoveryResponses() {
        var slot = new SourceTransferSlot(source);
        var ticket = slot.prepare(intent(), confirmation(42), 0, 100);
        var sourceReceipt = new TransferReceipt(ticket, UUID.randomUUID(), UUID.randomUUID(),
                TransferReceipt.Kind.SOURCE_CLOSED_TRIGGER_POSSIBLE);
        var targetReceipt = new TransferReceipt(ticket, UUID.randomUUID(), UUID.randomUUID(),
                TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED);
        assertDoesNotThrow(() -> new TransferRetirementProof(ticket, sourceReceipt, targetReceipt, null));
        var other = new TransferTicket(UUID.randomUUID(), ticket.clusterId(), ticket.groupId(),
                ticket.sourceNodeId(), ticket.sourceIncarnation(), ticket.sourceTerm(),
                ticket.sequence(), ticket.targetNodeId(), ticket.targetIncarnation(),
                ticket.configurationLogIndex(), ticket.configurationDigest(),
                ticket.inputDigest(), ticket.purpose(), null);
        var unrelated = new TransferReceipt(other, UUID.randomUUID(), UUID.randomUUID(),
                TransferReceipt.Kind.TARGET_CLOSED_NOT_CONSUMED);
        assertThrows(IllegalArgumentException.class,
                () -> new TransferRetirementProof(ticket, sourceReceipt, unrelated, null));
        assertThrows(IllegalArgumentException.class,
                () -> new TransferRetirementProof(ticket, null, null, confirmation(42)));
    }

    @Test
    void explicitNewRecoveryCanReplaceOnlyAClosedNeverTriggeredPreparation() {
        var slot = new SourceTransferSlot(source);
        var original = slot.prepare(intent(), confirmation(42), 0, 100);
        slot.start(original, 1, 100);
        assertTrue(slot.claimTrigger(original, 2));
        var first = recoveryIntent(original);
        var expired = slot.prepareRecovery(original, first, confirmation(42), 3, 10);
        assertThrows(TransferFailure.class,
                () -> slot.prepareRecovery(original, recoveryIntent(original), confirmation(42), 4, 100));
        var receipt = slot.retire(expired, UUID.randomUUID(), UUID.randomUUID());
        assertEquals(TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER, receipt.kind());
        slot.install(new TransferRetirementProof(expired, receipt, null, null));
        var replacement = slot.prepareRecovery(original, recoveryIntent(original), confirmation(42), 15, 100);
        assertTrue(replacement.sequence() > expired.sequence());
        assertThrows(TransferFailure.class, () -> slot.start(expired, 16, 100));
        slot.start(replacement, 17, 100);
        assertTrue(slot.claimTrigger(replacement, 18));
        slot.retire(replacement, UUID.randomUUID(), UUID.randomUUID());
        assertThrows(TransferFailure.class, () -> slot.prepareRecovery(
                original, recoveryIntent(original), confirmation(42), 19, 100));
    }

    @Test
    void expiredAndRetiredSourceStatesDoNotRetainADueTimer() {
        var slot = new SourceTransferSlot(source);
        assertEquals(Long.MAX_VALUE, slot.nextDeadlineNanos());
        var ticket = slot.prepare(intent(), confirmation(42), 10, 100);
        assertEquals(110, slot.nextDeadlineNanos());
        slot.start(ticket, 20, 10, 30);
        assertEquals(50, slot.nextDeadlineNanos());
        slot.claimTrigger(ticket, 21);
        assertEquals(50, slot.nextDeadlineNanos());
        slot.expire(50);
        assertEquals(Long.MAX_VALUE, slot.nextDeadlineNanos());
        assertTrue(slot.blocked(), "timer retirement does not erase trigger ambiguity");
    }

    private TransferIntent recoveryIntent(TransferTicket original) {
        return new TransferIntent(original.operationId(), source.nodeId(), source.incarnation(),
                TransferIntent.digest(source.clusterId(), source.groupId(), source.nodeId(),
                        TransferPurpose.REVALIDATE_TERM), TransferPurpose.REVALIDATE_TERM, UUID.randomUUID());
    }

    private TransferIntent intent() {
        return new TransferIntent(UUID.randomUUID(), target.nodeId(), target.incarnation(),
                TransferIntent.digest(source.clusterId(), source.groupId(), target.nodeId(),
                        TransferPurpose.TRANSFER), TransferPurpose.TRANSFER, null);
    }

    private LeadershipConfirmation confirmation(long term) {
        return new LeadershipConfirmation(source.clusterId(), source.groupId(), source.nodeId(),
                source.incarnation(), term, 5, "c".repeat(64), 10, UUID.randomUUID());
    }

    private static ReplicaIdentity identity(String node) {
        return new ReplicaIdentity(new ClusterId("c"), new GroupId("g"), new NodeId(node),
                ReplicaIncarnation.fresh());
    }
}
