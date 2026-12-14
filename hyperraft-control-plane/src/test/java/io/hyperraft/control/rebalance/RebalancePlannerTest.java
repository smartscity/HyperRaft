package io.hyperraft.control.rebalance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.placement.PlacementTopology;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.topology.ThreeZonePolicy;
import io.hyperraft.core.topology.TopologyLocation;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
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
    private static final NodeId REMOTE = new NodeId("remote");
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
    void protectedReplacementsKeepOneVoterPerZoneThroughCatchUpAndLeaderTransfer() {
        var protectedPlanner = threeZonesFor(GROUP);
        var target = target(Set.of(D, E, F), Set.of(A, B));
        var voters = Set.of(A, B, C);
        var all = Set.of(A, B, C, D, E, F);
        // B is the first non-Leader to leave. D sorts first but occupies A's zone.
        var missing = observe(voters, Set.of(D, E), Set.of(A, B, C, D, E), A, Map.of());
        assertEquals(new RebalanceAction.EnsureReplica(F), protectedPlanner.next(missing, target));
        var hosted = observe(voters, Set.of(D, E), all, A, Map.of());
        assertEquals(new RebalanceAction.AddLearner(F), protectedPlanner.next(hosted, target));
        var catchingUp = observe(voters, Set.of(D, E, F), all, A, Map.of(F, 8L));
        assertEquals(new RebalanceAction.Wait(RebalanceAction.Wait.Reason.CATCH_UP, F, 10, 8),
                protectedPlanner.next(catchingUp, target));
        assertEquals(new RebalanceAction.ReplaceVoter(B, F, true),
                protectedPlanner.next(catchingUp, target, node -> node.equals(F) ? 8L : 10L));

        var second = observe(Set.of(A, F, C), Set.of(B, D, E), all, A, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(C, E, false), protectedPlanner.next(second, target));
        var leaderLast = observe(Set.of(A, F, E), Set.of(B, D), all, A, Map.of());
        assertEquals(new RebalanceAction.TransferLeadership(A, E), protectedPlanner.next(leaderLast, target));
        var transferred = observe(Set.of(A, F, E), Set.of(B, D), all, E, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(A, D, true), protectedPlanner.next(transferred, target));
        var complete = observe(target.voters(), target.learners(), target.nodes(), E, Map.of());
        assertInstanceOf(RebalanceAction.Complete.class, protectedPlanner.next(complete, target));
    }

    @Test
    void everyProtectedSwapKeepsBothJointMajoritiesAfterLossOfAnyOneZone() {
        var protectedPlanner = threeZonesFor(GROUP);
        var zones = List.of(Set.of(A, D), Set.of(B, F), Set.of(C, E));
        var all = Set.of(A, B, C, D, E, F);
        for (var first : zones.get(0)) {
            for (var second : zones.get(1)) {
                for (var third : zones.get(2)) {
                    var voters = Set.of(first, second, third);
                    var learners = new HashSet<>(all);
                    learners.removeAll(voters);
                    var target = target(learners, Set.of(first, second));
                    var previous = new GroupMembershipConfig(voters, learners);
                    for (var leader : voters) {
                        var observation = observe(voters, learners, all, leader, Map.of());
                        var swap = assertInstanceOf(RebalanceAction.ReplaceVoter.class,
                                protectedPlanner.next(observation, target));
                        var nextVoters = new HashSet<>(voters);
                        nextVoters.remove(swap.source());
                        nextVoters.add(swap.target());
                        var joint = new JointMembership(previous, GroupMembershipConfig.voters(nextVoters));
                        for (var lost : zones) {
                            var survivors = new HashSet<>(all);
                            survivors.removeAll(lost);
                            assertTrue(joint.hasQuorum(survivors), joint + " lost " + lost);
                        }
                    }
                }
            }
        }
    }

    @Test
    void protectedPlannerRejectsUnsafeEndpointsEvenWhenNoWorkWouldBeNeeded() {
        var protectedPlanner = threeZonesFor(GROUP);
        var safe = target(Set.of(A, B, C), Set.of(D, E));
        var repeatedZone = target(Set.of(A, B, D), Set.of(C, E));
        var outsideLearner = target(Set.of(A, B, C), Set.of(D, REMOTE));
        var current = observe(safe.voters(), safe.learners(), safe.nodes(), A, Map.of());
        for (var unsafe : Set.of(repeatedZone, outsideLearner)) {
            var invalid = observe(unsafe.voters(), unsafe.learners(), unsafe.nodes(), A, Map.of());
            assertEquals(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP,
                    assertThrows(RebalanceFailure.class, () -> protectedPlanner.next(invalid, safe)).reason());
            assertEquals(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP,
                    assertThrows(RebalanceFailure.class, () -> protectedPlanner.next(invalid, unsafe)).reason());
            assertEquals(RebalanceFailure.Reason.INVALID_TARGET,
                    assertThrows(RebalanceFailure.class, () -> protectedPlanner.next(current, unsafe)).reason());
        }
    }

    @Test
    void unselectedGroupKeepsLexicalOrderAndCanStillGrowOrShrinkItsVoterSet() {
        var otherGroupProtected = threeZonesFor(new GroupId("another-group"));
        var all = Set.of(A, B, C, D, E, F);
        var swap = observe(Set.of(A, B, C), Set.of(D, E, F), all, A, Map.of());
        assertEquals(new RebalanceAction.ReplaceVoter(B, D, true),
                otherGroupProtected.next(swap, target(Set.of(D, E, F), Set.of(A, B))));
        var target = target(Set.of(A, B, C), Set.of(D, E));
        var underfull = observe(Set.of(A, B), Set.of(C, D, E), all, A, Map.of());
        var overfull = observe(Set.of(A, B, C, F), Set.of(D, E), all, A, Map.of());
        assertEquals(new RebalanceAction.AddVoter(C), otherGroupProtected.next(underfull, target));
        assertEquals(new RebalanceAction.RemoveVoter(F), otherGroupProtected.next(overfull, target));

        var protectedPlanner = threeZonesFor(GROUP);
        for (var unsafe : Set.of(underfull, overfull)) {
            assertEquals(RebalanceFailure.Reason.INVALID_ACTUAL_MEMBERSHIP,
                    assertThrows(RebalanceFailure.class, () -> protectedPlanner.next(unsafe, target)).reason());
        }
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
        var protectedPlanner = threeZonesFor(GROUP);
        var waiting = RebalanceAction.Wait.forReason(RebalanceAction.Wait.Reason.MEMBERSHIP_CHANGE);
        assertEquals(waiting, protectedPlanner.next(joint, target));
        assertEquals(waiting, protectedPlanner.next(uncommitted, target));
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

    private static RebalancePlanner threeZonesFor(GroupId group) {
        var locations = Map.of(
                A, new TopologyLocation("east", "z1", "host-a"),
                B, new TopologyLocation("east", "z2", "host-b"),
                C, new TopologyLocation("east", "z3", "host-c"),
                D, new TopologyLocation("east", "z1", "host-d"),
                E, new TopologyLocation("east", "z3", "host-e"),
                F, new TopologyLocation("east", "z2", "host-f"),
                REMOTE, new TopologyLocation("west", "z1", "host-remote"));
        var zones = new ThreeZonePolicy("east", Set.of("z1", "z2", "z3"), locations);
        return new RebalancePlanner(new PlacementTopology("r1", locations, Map.of(group, zones)));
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
        for (NodeId node : Set.of(A, B, C, D, E, F, REMOTE)) {
            result.put(node, new ReplicaObservation(node, true, hosted.contains(node),
                    matches.getOrDefault(node, 10L), hosted.contains(node)));
        }
        return result;
    }
}
