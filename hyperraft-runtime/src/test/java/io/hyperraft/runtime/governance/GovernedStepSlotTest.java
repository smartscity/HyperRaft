package io.hyperraft.runtime.governance;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.leadership.*;
import io.hyperraft.core.membership.model.*;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GovernedStepSlotTest {
    private final UUID authority = UUID.randomUUID();
    private final UUID incarnation = UUID.randomUUID();
    private final ClusterId cluster = new ClusterId("c");
    private final NodeId node = new NodeId("a");
    private final GroupMembershipConfig members = new GroupMembershipConfig(Set.of(node), Set.of());
    private final String digest = MembershipDigest.of(new GroupMembership(new StableMembership(members), 3));

    @Test
    void retireWinsBeforeStartAndExpirationDoesNotRenew() {
        var slot = slot("g");
        slot.retire();
        assertEquals(AdminStepFailure.Reason.STEP_RETIRED,
                assertThrows(AdminStepFailure.class, () -> slot.claim(1)).reason());
        var evidence = observe(slot);
        assertEquals(AdminStepObservation.EffectState.NOT_STARTED, evidence.effectState());
        assertTrue(evidence.safeToClose());
        var expired = slot("g");
        expired.expire(101);
        assertThrows(AdminStepFailure.class, () -> expired.claim(102));
        assertFalse(expired.blocksNewStep());
    }

    @Test
    void startWinsRetirementCannotCancelAcceptedIoOrGuessItsHistory() {
        var slot = slot("g");
        assertTrue(slot.claim(1));
        assertFalse(slot.claim(2));
        slot.retire();
        slot.expire(10000);
        assertFalse(observe(slot).safeToClose());
        assertEquals(AdminStepObservation.EffectState.ACCEPTED_PENDING, observe(slot).effectState());
        assertThrows(AdminStepFailure.class, () -> slot.fenceMembership(proof(5)));
        slot.failedAfterAcceptance();
        assertTrue(slot.blocksNewStep());
        assertThrows(AdminStepFailure.class, () -> slot.fenceMembership(proof(4)));
        slot.fenceMembership(proof(5));
        assertEquals(AdminStepObservation.EffectState.UNKNOWN, observe(slot).effectState());
        assertTrue(observe(slot).safeToClose());
        assertFalse(slot.claim(10001));
    }

    @Test
    void completionIsImmutableAndSynchronousRejectionIsSafe() {
        var slot = slot("g");
        slot.claim(1);
        var effect = AdminStepEffect.Membership.of(new GroupMembership(new StableMembership(members), 4));
        slot.complete(effect);
        slot.retire();
        slot.complete(effect);
        assertEquals(effect, observe(slot).outcome());
        assertThrows(IllegalStateException.class,
                () -> slot.complete(AdminStepEffect.Membership.of(
                        new GroupMembership(new StableMembership(members), 5))));
        var rejected = slot("g");
        rejected.claim(1);
        rejected.rejectBeforeEffect();
        assertTrue(observe(rejected).safeToClose());
        assertThrows(AdminStepFailure.class, () -> rejected.claim(2));
    }

    @Test
    void localHigherTermSettlementPreservesUnknownAndDoesNotInventQuorumEvidence() {
        var slot = slot("g");
        slot.claim(1);
        assertThrows(AdminStepFailure.class, () -> slot.settleLocalMembership(5));
        slot.failedAfterAcceptance();
        assertThrows(AdminStepFailure.class, () -> slot.settleLocalMembership(4));
        slot.settleLocalMembership(5);
        var observed = observe(slot);
        assertTrue(observed.safeToClose());
        assertNull(observed.confirmation());
        assertEquals(AdminStepObservation.EffectState.UNKNOWN, observed.effectState());
        assertFalse(slot.claim(200));
    }

    @Test
    void windowNeverEvictsAnUnresolvedHoleAndDoesNotReuseRetiredSequences() {
        var window = new GovernedStepWindow(authority, cluster, node, incarnation, 2);
        var first = window.prepare(intent("g"), 0, 100);
        first.claim(1);
        var second = window.prepare(intent("other"), 2, 100);
        second.retire();
        assertThrows(AdminStepFailure.class, () -> window.prepare(intent("third"), 3, 100));
        assertEquals(0, window.retiredThrough());
        first.failedAfterAcceptance();
        assertThrows(AdminStepFailure.class, () -> window.prepare(intent("g"), 4, 100));
        first.fenceMembership(proof(5));
        var third = window.prepare(intent("third"), 5, 100);
        assertEquals(3, third.ticket().issuerSequence());
        assertEquals(2, window.retiredThrough());
        assertThrows(AdminStepFailure.class, () -> window.require(first.ticket()));
        assertEquals(third, window.prepare(third.intent(), 6, 1000));
        third.expire(106);
        assertThrows(AdminStepFailure.class, () -> third.claim(107));
        var restarted = new GovernedStepWindow(authority, cluster, node, UUID.randomUUID(), 2);
        assertEquals(AdminStepFailure.Reason.INSTANCE_CHANGED,
                assertThrows(AdminStepFailure.class, () -> restarted.require(third.ticket())).reason());
    }

    @Test
    void onlyPreparedStepsContributeExpiryToTheWindow() {
        var window = new GovernedStepWindow(authority, cluster, node, incarnation, 2);
        var first = window.prepare(intent("g"), 0, 100);
        var second = window.prepare(intent("other"), 10, 200);
        assertEquals(100, window.nextDeadlineNanos());
        first.claim(1);
        assertEquals(210, window.nextDeadlineNanos());
        window.expire(210);
        assertEquals(Long.MAX_VALUE, window.nextDeadlineNanos());
        assertTrue(first.blocksNewStep(), "an accepted effect has no timer but still blocks replacement");
        assertFalse(second.blocksNewStep());
    }

    private GovernedStepSlot slot(String group) {
        var intent = intent(group);
        return new GovernedStepSlot(intent, AdminStepTicket.issued(intent, 1), 0, 100);
    }

    private AdminStepIntent intent(String group) {
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), cluster,
                new GroupId(group), node, incarnation, new AdminStepVersions.Membership(4, 3, digest, null),
                new AdminStepInput.Membership(AdminStepInput.Change.REMOVE_LEARNER,
                        new NodeId("b"), null, false));
    }

    private AdminStepObservation observe(GovernedStepSlot slot) {
        return slot.observe(UUID.randomUUID(), 0, slot.intent().expectedVersions(), null);
    }

    private LeadershipConfirmation proof(long term) {
        return new LeadershipConfirmation(cluster, new GroupId("g"), node,
                new ReplicaIncarnation(incarnation), term, 3, digest, 10, UUID.randomUUID());
    }
}
