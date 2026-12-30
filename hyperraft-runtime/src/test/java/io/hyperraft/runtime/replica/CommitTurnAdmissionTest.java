package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.replica.PriorApplyTurn.Demand;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * CW10, CW11 and CW78. The scheduling decision owns no request.
 * The ordinary due rule and control priority remain in force.
 */
@Isolated("Select the coordinated policy before constructing the inbox")
final class CommitTurnAdmissionTest {
    private static final String OPTION = "hyperraft.experimental.coordinatedWrites";
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId PEER = new NodeId("peer");
    private String previous;
    private ReplicaInbox inbox;

    @BeforeEach
    void start() {
        previous = System.setProperty(OPTION, "true");
        var membership = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL, PEER)));
        var topology = new ReplicaTopology(new ClusterId("cluster"), new GroupId("group"), LOCAL, membership,
                Map.of(LOCAL, new Endpoint("localhost", 20101), PEER, new Endpoint("localhost", 20102)));
        inbox = new ReplicaInbox(topology);
        inbox.start();
    }

    @AfterEach
    void restore() {
        try {
            inbox.stop(new IllegalStateException("fixture closed"));
        } finally {
            if (previous == null) {
                System.clearProperty(OPTION);
            } else {
                System.setProperty(OPTION, previous);
            }
        }
    }

    @Test
    void onePendingAppendEndsTheDuePolicyYieldWithoutTransferringItsCredits() {
        assertEquals(Demand.EMPTY, inbox.armSuccessor(3, false).kind());
        var result = inbox.append(new byte[] {1});
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, false).kind());
        assertFalse(result.isDone());
        assertTrue(inbox.stageAppend(-1, AppendMailbox.Seal.DUE, batch -> {
            assertFalse(Thread.holdsLock(inbox));
            batch.getFirst().result().complete(null);
        }));
        assertTrue(result.isDone());
        assertEquals(Demand.EMPTY, inbox.armSuccessor(3, false).kind());
        inbox.closeAdmission();
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, false).kind());
    }

    @Test
    void administrativeBarrierKeepsBothRequestsUntilExplicitSettlement() {
        var change = inbox.change(ReplicaInbox.MembershipAction.ADD_LEARNER, new NodeId("learner"));
        var write = inbox.append(new byte[] {1});
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, false).kind());
        assertFalse(inbox.stageAppend(-1, AppendMailbox.Seal.DUE, batch -> {
            throw new AssertionError("priority bypass");
        }));
        assertFalse(change.isDone());
        assertFalse(write.isDone());
        inbox.stop(new IllegalStateException("cancelled"));
        assertTrue(change.isCompletedExceptionally());
        assertTrue(write.isCompletedExceptionally());
    }

    @Test
    void fullBoundaryRetainsOrderAndSettlesExactlyOnceOutsideTheMonitor() {
        assertEquals(Demand.EMPTY, inbox.armSuccessor(3, true).kind());
        var requests = new java.util.ArrayList<java.util.concurrent.CompletableFuture<?>>();
        for (int i = 0; i < 32; i++) {
            requests.add(inbox.append(new byte[] {(byte) i}, null, 3));
            assertEquals(i == 31, inbox.reservationReady());
            assertEquals(i == 31 ? Demand.DISPATCH : Demand.PARTIAL, inbox.armSuccessor(3, true).kind());
        }
        assertTrue(requests.stream().noneMatch(java.util.concurrent.Future::isDone));
        assertTrue(inbox.stageAppend(3, AppendMailbox.Seal.FULL, batch -> {
            assertFalse(Thread.holdsLock(inbox));
            assertEquals(32, batch.size());
            for (int i = 0; i < batch.size(); i++) {
                assertEquals(i, batch.get(i).payload()[0]);
                assertTrue(batch.get(i).result().complete(null));
            }
        }));
        assertFalse(inbox.reservationReady());
        assertTrue(requests.stream().allMatch(java.util.concurrent.Future::isDone));
        assertEquals(Demand.EMPTY, inbox.armSuccessor(3, true).kind());
    }

    @Test
    void mixedPinsAndStopLeaveTheInboxInChargeOfEveryReceipt() {
        var first = inbox.append(new byte[1], null, 3);
        assertEquals(Demand.PARTIAL, inbox.armSuccessor(3, true).kind());
        var next = inbox.append(new byte[1], null, 4);
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, true).kind());
        assertFalse(inbox.stageAppend(3, AppendMailbox.Seal.DUE, batch -> {
            throw new AssertionError("stale term escaped");
        }));
        assertFalse(first.isDone());
        assertFalse(next.isDone());
        inbox.closeAdmission();
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, true).kind());
        inbox.stop(new IllegalStateException("shutdown"));
        assertTrue(first.isCompletedExceptionally());
        assertTrue(next.isCompletedExceptionally());
    }

    @Test
    void controlArrivingDuringAPartialOverridesThePublicationTurn() {
        var first = inbox.append(new byte[1]);
        assertEquals(Demand.PARTIAL, inbox.armSuccessor(3, true).kind());
        var change = inbox.change(ReplicaInbox.MembershipAction.ADD_LEARNER, new NodeId("learner"));
        assertEquals(Demand.DISPATCH, inbox.armSuccessor(3, true).kind());
        assertFalse(first.isDone());
        assertFalse(change.isDone());
    }

    @Test
    void priorityWorkCancelsLeaderArmingAndClosingDisarmsTheQueue() {
        var events = new CompletionBatch();
        var pending = inbox.append(new byte[1]);
        assertTrue(inbox.armPublication(events));
        var request = inbox.change(ReplicaInbox.MembershipAction.ADD_LEARNER, new NodeId("learner"));
        assertTrue(events.ready());
        assertFalse(inbox.armPublication(events));
        inbox.stop(new IllegalStateException("stop"));
        assertFalse(inbox.armPublication(events));
        assertTrue(pending.isCompletedExceptionally());
        assertTrue(request.isCompletedExceptionally());
    }
}
