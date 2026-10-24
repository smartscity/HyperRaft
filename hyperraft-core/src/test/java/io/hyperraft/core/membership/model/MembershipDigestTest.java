package io.hyperraft.core.membership.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.hyperraft.core.identity.NodeId;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MembershipDigestTest {
    @Test
    void orderIsCanonicalAndConfigurationIndexPreventsAba() {
        var first = new StableMembership(new GroupMembershipConfig(
                Set.of(new NodeId("b"), new NodeId("a")), Set.of(new NodeId("c"))));
        var second = new StableMembership(new GroupMembershipConfig(
                Set.of(new NodeId("a"), new NodeId("b")), Set.of(new NodeId("c"))));
        assertEquals(MembershipDigest.of(new GroupMembership(first, 10)),
                MembershipDigest.of(new GroupMembership(second, 10)));
        assertNotEquals(MembershipDigest.of(new GroupMembership(first, 10)),
                MembershipDigest.of(new GroupMembership(first, 12)));
    }

    @Test
    void jointDigestRetainsDirectionAndSeparateLearnerSets() {
        var a = new NodeId("a");
        var b = new NodeId("b");
        var c = new NodeId("c");
        var d = new NodeId("d");
        var old = new GroupMembershipConfig(Set.of(a, b), Set.of(c, d));
        var next = new GroupMembershipConfig(Set.of(a, c), Set.of(b, d));
        var withoutOldLearner = new GroupMembershipConfig(Set.of(a, b), Set.of(c));
        assertEquals(new JointMembership(old, next).learners(),
                new JointMembership(withoutOldLearner, next).learners());
        var digest = MembershipDigest.of(new GroupMembership(new JointMembership(old, next), 2));
        assertNotEquals(digest, MembershipDigest.of(
                new GroupMembership(new JointMembership(next, old), 2)));
        assertNotEquals(digest, MembershipDigest.of(
                new GroupMembership(new JointMembership(withoutOldLearner, next), 2)));
    }
}
