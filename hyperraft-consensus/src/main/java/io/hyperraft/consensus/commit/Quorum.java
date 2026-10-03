package io.hyperraft.consensus.commit;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Set;

public final class Quorum {
    private Quorum() {
    }

    public static int majority(Membership membership) {
        return membership.currentMembers().size() / 2 + 1;
    }

    public static boolean reached(Membership membership, Set<NodeId> granted) {
        long count = granted.stream().filter(membership::isVoter).distinct().count();
        return count >= majority(membership);
    }

    /**
     * Delegates Stable or Joint quorum to the effective Membership domain.
     */
    public static boolean reached(GroupMembership membership, Set<NodeId> granted) {
        return membership.hasQuorum(granted);
    }
}
