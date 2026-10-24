package io.hyperraft.consensus.commit;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import java.util.Set;

public final class Quorum {
    private Quorum() {
    }

    /**
     * Delegates Stable or Joint quorum to the effective GroupMembership domain.
     */
    public static boolean reached(GroupMembership membership, Set<NodeId> granted) {
        return membership.hasQuorum(granted);
    }
}
