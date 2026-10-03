package io.hyperraft.control.rebalance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Exercises one-action reconciliation against authoritative state snapshots.
 */
final class RebalancePlannerTest {
    private static final GroupId GROUP = new GroupId("rebalance-planner");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final NodeId E = new NodeId("e");
    private static final NodeId F = new NodeId("f");
    private final RebalancePlanner planner = new RebalancePlanner();

    @Test
    void learnerReplacementAddsAndCatchesUpBeforeRemovingSource() {
        var target = target(Set.of(A, B, C), Set.of(E, F));
        var initial = observe(Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E),
                A, Map.of());
        assertEquals(new RebalanceAction.EnsureReplica(F), planner.next(initial, target));

        var created = observe(Set.of(A, B, C), Set.of(D, E), Set.of(A, B, C, D, E, F),
                A, Map.of());
        assertEquals(new RebalanceAction.AddLearner(F), planner.next(created, target));

        var added = observe(Set.of(A, B, C), Set.of(D, E, F),
                Set.of(A, B, C, D, E, F), A, Map.of(F, 8L));
        assertEquals(new RebalanceAction.Wait(RebalanceAction.Wait.Reason.CATCH_UP,
                F, 10, 8), planner.next(added, target));

        var caughtUp = observe(Set.of(A, B, C), Set.of(D, E, F),
                Set.of(A, B, C, D, E, F), A, Map.of(F, 10L));
        assertEquals(new RebalanceAction.RemoveLearner(D), planner.next(caughtUp, target));
        var removed = observe(Set.of(A, B, C), Set.of(E, F),
                Set.of(A, B, C, D, E, F), A, Map.of());
        assertEquals(new RebalanceAction.DestroyReplica(D), planner.next(removed, target));
        var converged = observe(Set.of(A, B, C), Set.of(E, F),
                Set.of(A, B, C, E, F), A, Map.of());
        assertInstanceOf(RebalanceAction.Complete.class, planner.next(converged, target));
    }

    @Test
    void roleSwapReplacesOneCaughtUpVoterAndRetainsSourceAsLearner() {
        var target = target(Set.of(A, B, D), Set.of(C, E));
        var actual = observe(Set.of(A, B, C), Set.of(D, E),
                Set.of(A, B, C, D, E), A, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(C, D, true),
                planner.next(actual, target));

        var afterResponseLoss = observe(Set.of(A, B, D), Set.of(C, E),
                Set.of(A, B, C, D, E), A, Map.of());
        assertInstanceOf(RebalanceAction.Complete.class,
                planner.next(afterResponseLoss, target));
    }

    @Test
    void missingVoterIsPreparedBeforeOneAtomicReplacement() {
        var target = target(Set.of(A, B, F), Set.of(D, E));
        assertEquals(new RebalanceAction.EnsureReplica(F),
                planner.next(observe(Set.of(A, B, C), Set.of(D, E),
                        Set.of(A, B, C, D, E), A, Map.of()), target));
        assertEquals(new RebalanceAction.AddLearner(F),
                planner.next(observe(Set.of(A, B, C), Set.of(D, E),
                        Set.of(A, B, C, D, E, F), A, Map.of()), target));
        assertEquals(new RebalanceAction.ReplaceVoter(C, F, false),
                planner.next(observe(Set.of(A, B, C), Set.of(D, E, F),
                        Set.of(A, B, C, D, E, F), A, Map.of(F, 10L)), target));
    }

    @Test
    void currentLeaderIsTransferredToRetainedVoterBeforeRemoval() {
        var target = target(Set.of(B, C, F), Set.of(D, E));
        var actual = observe(Set.of(A, B, C), Set.of(D, E, F),
                Set.of(A, B, C, D, E, F), A, Map.of(F, 10L));
        assertEquals(new RebalanceAction.TransferLeadership(A, B),
                planner.next(actual, target));
        var transferred = observe(Set.of(A, B, C), Set.of(D, E, F),
                Set.of(A, B, C, D, E, F), B, Map.of(F, 10L));
        assertEquals(new RebalanceAction.ReplaceVoter(A, F, false),
                planner.next(transferred, target));
    }

    @Test
    void completelyDifferentVoterSetPicksNonLeaderSourceFirst() {
        var target = target(Set.of(D, E, F), Set.of(A, B));
        var actual = observe(Set.of(A, B, C), Set.of(D, E, F),
                Set.of(A, B, C, D, E, F), A, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(B, D, true),
                planner.next(actual, target));
        var next = observe(Set.of(A, C, D), Set.of(B, E, F),
                Set.of(A, B, C, D, E, F), A, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(C, E, false),
                planner.next(next, target));
        var leaderLast = observe(Set.of(A, D, E), Set.of(B, F),
                Set.of(A, B, C, D, E, F), A, Map.of());
        assertEquals(new RebalanceAction.TransferLeadership(A, D),
                planner.next(leaderLast, target));
    }

    @Test
    void jointMembershipAndUncommittedStableEntryAreNeverFinal() {
        var current = new GroupMembershipConfig(Set.of(A, B, C), Set.of(D, E));
        var next = new GroupMembershipConfig(Set.of(A, B, D), Set.of(C, E));
        var target = target(next.voters(), next.learners());
        var joint = new RebalanceObservation(GROUP,
                new GroupMembership(new JointMembership(current, next), 9), A, 10, false,
                replicas(Set.of(A, B, C, D, E), Map.of()));
        assertEquals(RebalanceAction.Wait.forReason(
                RebalanceAction.Wait.Reason.MEMBERSHIP_CHANGE),
                planner.next(joint, target));
        var uncommitted = new RebalanceObservation(GROUP,
                new GroupMembership(new StableMembership(next), 11), A, 10, false,
                replicas(Set.of(A, B, C, D, E), Map.of()));
        assertEquals(RebalanceAction.Wait.forReason(
                RebalanceAction.Wait.Reason.MEMBERSHIP_CHANGE),
                planner.next(uncommitted, target));
    }

    @Test
    void targetUnavailableFailsWithoutChoosingFallbackOrRemovingSource() {
        var target = target(Set.of(A, B, F), Set.of(D, E));
        var nodes = new HashMap<>(replicas(Set.of(A, B, C, D, E), Map.of()));
        nodes.put(F, new ReplicaObservation(F, false, false, -1, false));
        var actual = new RebalanceObservation(GROUP,
                GroupMembership.bootstrap(new GroupMembershipConfig(
                        Set.of(A, B, C), Set.of(D, E))), A, 10, false, nodes);
        var failure = assertThrows(RebalanceFailure.class,
                () -> planner.next(actual, target));
        assertEquals(RebalanceFailure.Reason.TARGET_UNAVAILABLE, failure.reason());
    }

    @Test
    void missingFinalReplicaIsRecreatedBeforeCompletion() {
        var target = target(Set.of(A, B, C), Set.of(D, E));
        var actual = observe(Set.of(A, B, C), Set.of(D, E),
                Set.of(A, B, C, D), A, Map.of());
        assertEquals(new RebalanceAction.EnsureReplica(E), planner.next(actual, target));
    }

    private static GroupPlacementTarget target(Set<NodeId> voters, Set<NodeId> learners) {
        return new GroupPlacementTarget(GROUP, voters, learners);
    }

    private static RebalanceObservation observe(Set<NodeId> voters, Set<NodeId> learners,
                                                 Set<NodeId> hosted, NodeId leader,
                                                 Map<NodeId, Long> matches) {
        return new RebalanceObservation(GROUP,
                GroupMembership.bootstrap(new GroupMembershipConfig(voters, learners)),
                leader, 10, false, replicas(hosted, matches));
    }

    private static Map<NodeId, ReplicaObservation> replicas(Set<NodeId> hosted,
                                                            Map<NodeId, Long> matches) {
        Map<NodeId, ReplicaObservation> result = new HashMap<>();
        for (NodeId node : Set.of(A, B, C, D, E, F)) {
            result.put(node, new ReplicaObservation(node, true, hosted.contains(node),
                    matches.getOrDefault(node, 10L), hosted.contains(node)));
        }
        return result;
    }
}
