package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.Set;

/**
 * Effective Raft quorum rule, stable or joint, for one Group.
 */
public sealed interface MembershipConfiguration permits StableMembership, JointMembership {
    /**
     * Returns all voters eligible to participate in an election round.
     */
    Set<NodeId> voters();

    /**
     * Returns all learners receiving replication without voting rights.
     */
    Set<NodeId> learners();

    /**
     * Returns whether the voter acknowledgements satisfy this configuration.
     */
    boolean hasQuorum(Set<NodeId> acknowledged);

    /**
     * Returns every peer that must be considered for replication.
     */
    Set<NodeId> participants();
}
