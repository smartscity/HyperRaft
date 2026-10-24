package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;
import java.util.Set;

/**
 * The effective Raft membership rule and the log position that established it.
 *
 * <p>The configuration is immutable. The local Replica owner replaces this value only
 * after a configuration log mutation is durable or during verified recovery.
 */
public record GroupMembership(MembershipConfiguration configuration,
                              long configurationLogIndex) {
    public GroupMembership {
        Objects.requireNonNull(configuration, "configuration");
        if (configurationLogIndex < 0) {
            throw new IllegalArgumentException("configurationLogIndex");
        }
    }

    /**
     * Returns the first configuration for a Group with no Raft history.
     */
    public static GroupMembership bootstrap(GroupMembershipConfig initial) {
        return new GroupMembership(new StableMembership(initial), 0);
    }

    /**
     * Returns whether a node may vote or campaign under this configuration.
     */
    public boolean isVoter(NodeId nodeId) {
        return configuration.voters().contains(nodeId);
    }

    /**
     * Returns whether a node receives replication without voting on either side.
     */
    public boolean isLearner(NodeId nodeId) {
        return configuration.learners().contains(nodeId);
    }

    /**
     * Returns whether a node participates in the effective configuration.
     */
    public boolean contains(NodeId nodeId) {
        return isVoter(nodeId) || isLearner(nodeId);
    }

    /**
     * Returns whether acknowledgements satisfy the effective quorum rule.
     */
    public boolean hasQuorum(Set<NodeId> acknowledged) {
        return configuration.hasQuorum(acknowledged);
    }
}
