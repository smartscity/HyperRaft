package io.hyperraft.consensus.commit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.Set;
import org.junit.jupiter.api.Test;

class QuorumTest {
    @Test
    void learnersCannotRaiseTheVoterMajorityOrSupplyVotes() {
        NodeId a = new NodeId("a");
        NodeId b = new NodeId("b");
        NodeId c = new NodeId("c");
        NodeId learner = new NodeId("learner");
        GroupMembership membership = GroupMembership.bootstrap(
                new GroupMembershipConfig(Set.of(a, b, c), Set.of(learner)));
        assertTrue(Quorum.reached(membership, Set.of(a, b)));
        assertFalse(Quorum.reached(membership, Set.of(a, learner)));
    }
}
