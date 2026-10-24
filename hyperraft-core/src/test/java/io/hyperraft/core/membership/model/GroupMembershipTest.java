package io.hyperraft.core.membership.model;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.NodeId;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Exercises disjoint member roles and overlapping Joint Consensus quorums. */
class GroupMembershipTest {
    private static final NodeId A = new NodeId("A");
    private static final NodeId B = new NodeId("B");
    private static final NodeId C = new NodeId("C");
    private static final NodeId D = new NodeId("D");
    private static final NodeId E = new NodeId("E");

    @Test
    void learnerNeverCountsAndConfigurationSetsRemainDisjoint() {
        GroupMembershipConfig config = new GroupMembershipConfig(Set.of(A, B, C), Set.of(D));
        GroupMembership membership = GroupMembership.bootstrap(config);
        assertTrue(membership.hasQuorum(Set.of(A, B)));
        assertFalse(membership.hasQuorum(Set.of(A, D)));
        assertFalse(membership.isVoter(D));
        assertTrue(membership.isLearner(D));
        assertTrue(membership.contains(D));
        assertFalse(membership.contains(E));
        assertThrows(IllegalArgumentException.class,
                () -> new GroupMembershipConfig(Set.of(A, B), Set.of(B)));
    }

    @Test
    void inputsAndEveryExposedSetAreImmutableAndZeroVotersAreRejected() {
        var voters = new java.util.HashSet<>(Set.of(A, B));
        var learners = new java.util.HashSet<>(Set.of(C));
        var config = new GroupMembershipConfig(voters, learners);
        voters.clear();
        learners.clear();
        assertEquals(Set.of(A, B), config.voters());
        assertEquals(Set.of(C), config.learners());
        assertThrows(UnsupportedOperationException.class, () -> config.voters().add(D));
        assertThrows(UnsupportedOperationException.class, () -> config.learners().clear());
        assertThrows(UnsupportedOperationException.class, () -> config.participants().remove(A));
        assertThrows(IllegalArgumentException.class,
                () -> new GroupMembershipConfig(Set.of(), Set.of(A)));
    }

    @Test
    void promotionAndDemotionUseBothConfigurationsWithoutDuplicateIdentity() {
        var before = new GroupMembershipConfig(Set.of(A, B, C), Set.of(D));
        var after = new GroupMembershipConfig(Set.of(A, B, D), Set.of(C));
        var joint = new GroupMembership(new JointMembership(before, after), 7);
        assertTrue(joint.isVoter(C));
        assertTrue(joint.isVoter(D));
        assertFalse(joint.isLearner(C));
        assertFalse(joint.isLearner(D));
        assertThrows(UnsupportedOperationException.class,
                () -> joint.configuration().voters().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> joint.configuration().learners().add(E));
        var stable = new GroupMembership(new StableMembership(after), 8);
        assertFalse(stable.isVoter(C));
        assertTrue(stable.isLearner(C));
        assertTrue(stable.isVoter(D));
    }

    @Test
    void jointRequiresEachSideRatherThanAUnionMajority() {
        GroupMembershipConfig old = GroupMembershipConfig.voters(Set.of(A, B, C));
        GroupMembershipConfig next = GroupMembershipConfig.voters(Set.of(B, D, E));
        GroupMembership joint = new GroupMembership(new JointMembership(old, next), 8);
        assertFalse(joint.hasQuorum(Set.of(A, B)));
        assertFalse(joint.hasQuorum(Set.of(B, D)));
        assertFalse(joint.hasQuorum(Set.of(B, C)));
        assertTrue(joint.hasQuorum(Set.of(A, B, D)));
        assertFalse(joint.hasQuorum(Set.of(A, C, D)));
        assertThrows(IllegalArgumentException.class, () -> new JointMembership(old, old));
    }
}
