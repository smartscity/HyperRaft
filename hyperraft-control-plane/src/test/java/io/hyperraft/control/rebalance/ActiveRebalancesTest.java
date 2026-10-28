package io.hyperraft.control.rebalance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies admission remains bounded when result callbacks resubmit before cleanup.
 */
class ActiveRebalancesTest {
    private static final GroupPlacementTarget TARGET = target("completed");
    private static final RebalanceObservation ACTUAL = new RebalanceObservation(TARGET.groupId(),
            new GroupMembership(new StableMembership(
                    new GroupMembershipConfig(TARGET.voters(), TARGET.learners())), 0),
            new NodeId("a"), 0, false, Map.of());

    @Test
    void successCallbackCanSubmitFreshWorkBeforeWorkerCleanup() {
        var active = new ActiveRebalances(1, 1);
        var old = active.admit(TARGET).operation();
        var submitted = old.result().thenApply(ignored -> active.admit(TARGET));
        old.complete(ACTUAL);
        var next = submitted.join();
        assertTrue(next.created());
        assertNotSame(old, next.operation());
        assertSame(next.operation(), active.admit(TARGET).operation());
    }

    @Test
    void failureCallbackCanReplaceTheTargetBeforeWorkerCleanup() {
        var active = new ActiveRebalances(1, 1);
        var old = active.admit(TARGET).operation();
        var replacement = new GroupPlacementTarget(TARGET.groupId(), TARGET.voters(),
                Set.of(new NodeId("e"), new NodeId("f")));
        var submitted = old.result().handle((ignored, failure) -> active.admit(replacement));
        old.fail(new RebalanceFailure(RebalanceFailure.Reason.TARGET_UNAVAILABLE));
        var next = submitted.join();
        assertTrue(next.created());
        assertEquals(replacement, next.operation().target());
    }

    @Test
    void oldWorkerCleanupCannotRemoveNewAdmissionOrReleaseItsNodeBudget() {
        var active = new ActiveRebalances(2, 1);
        var old = active.admit(TARGET).operation();
        old.fail(new RebalanceFailure(RebalanceFailure.Reason.TARGET_UNAVAILABLE));
        var next = active.admit(TARGET);
        assertTrue(next.created());
        active.release(old);
        assertSame(next.operation(), active.admit(TARGET).operation());
        assertEquals(RebalanceFailure.Reason.BACKPRESSURE,
                assertThrows(RebalanceFailure.class, () -> active.admit(target("other"))).reason());
        next.operation().fail(new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED));
        active.release(next.operation());
        assertTrue(active.admit(target("other")).created());
    }

    @Test
    void callbackCanUseReleasedGlobalAndNodeBudgetForAnotherGroup() {
        var active = new ActiveRebalances(1, 1);
        var old = active.admit(TARGET).operation();
        var submitted = old.result().thenApply(ignored -> active.admit(target("other")));
        old.complete(ACTUAL);
        assertTrue(submitted.join().created());
        active.release(old);
        assertEquals(Set.of(new GroupId("completed"), new GroupId("other")), active.statuses().keySet());
    }

    @Test
    void callerCancellationDoesNotReleaseAnExecutingWorkersAdmission() {
        var active = new ActiveRebalances(1, 1);
        var old = active.admit(TARGET).operation();
        old.result().cancel(false);
        assertSame(old, active.admit(TARGET).operation());
        assertEquals(RebalanceFailure.Reason.BACKPRESSURE,
                assertThrows(RebalanceFailure.class, () -> active.admit(target("other"))).reason());
        active.release(old);
        assertTrue(active.admit(target("other")).created());
    }

    private static GroupPlacementTarget target(String group) {
        return new GroupPlacementTarget(new GroupId(group),
                Set.of(new NodeId("a"), new NodeId("b"), new NodeId("c")),
                Set.of(new NodeId("d"), new NodeId("e")));
    }
}
