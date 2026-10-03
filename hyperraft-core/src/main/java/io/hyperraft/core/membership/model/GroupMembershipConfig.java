package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * One valid voter and learner configuration for a Raft Group.
 *
 * <p>The two sets are immutable and disjoint. At least one voter is required;
 * learners never participate in quorum decisions.
 */
public record GroupMembershipConfig(Set<NodeId> voters, Set<NodeId> learners) {
    public GroupMembershipConfig {
        Objects.requireNonNull(voters, "voters");
        Objects.requireNonNull(learners, "learners");
        voters = Set.copyOf(voters);
        learners = Set.copyOf(learners);
        if (voters.isEmpty() || voters.stream().anyMatch(Objects::isNull)
                || learners.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("invalid Group membership members");
        }
        Set<NodeId> overlap = new HashSet<>(voters);
        overlap.retainAll(learners);
        if (!overlap.isEmpty()) {
            throw new IllegalArgumentException("voters and learners overlap");
        }
    }

    /**
     * Creates a configuration with no learners for first Group bootstrap.
     */
    public static GroupMembershipConfig voters(Set<NodeId> voters) {
        return new GroupMembershipConfig(voters, Set.of());
    }

    /**
     * Returns all replication participants, including learners.
     */
    public Set<NodeId> participants() {
        Set<NodeId> all = new HashSet<>(voters);
        all.addAll(learners);
        return Set.copyOf(all);
    }

    /**
     * Returns whether distinct acknowledgements contain a strict voter majority.
     */
    public boolean hasQuorum(Set<NodeId> acknowledged) {
        Objects.requireNonNull(acknowledged, "acknowledged");
        return acknowledged.stream().filter(voters::contains).count() > voters.size() / 2;
    }
}
