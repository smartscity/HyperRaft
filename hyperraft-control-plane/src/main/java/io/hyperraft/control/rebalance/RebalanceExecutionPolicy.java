package io.hyperraft.control.rebalance;

import java.time.Duration;
import java.util.Objects;
import lombok.Builder;

/**
 * Bounded Group concurrency and stage-specific Rebalance wait limits.
 *
 * <p>A command timeout leaves actual Raft state unchanged by this policy and
 * causes the executor to observe again. Polling never implies catch-up.
 */
@Builder
public record RebalanceExecutionPolicy(int maxConcurrentGroups,
                                       int maxConcurrentGroupsPerNode,
                                       Duration pollInterval,
                                       Duration replicaTimeout, Duration membershipTimeout,
                                       Duration leadershipTimeout, Duration catchUpTimeout) {
    public RebalanceExecutionPolicy {
        if (maxConcurrentGroups < 1 || maxConcurrentGroupsPerNode < 1
                || maxConcurrentGroupsPerNode > maxConcurrentGroups) {
            throw new IllegalArgumentException("Rebalance concurrency limits");
        }
        requirePositive(pollInterval, "pollInterval");
        requirePositive(replicaTimeout, "replicaTimeout");
        requirePositive(membershipTimeout, "membershipTimeout");
        requirePositive(leadershipTimeout, "leadershipTimeout");
        requirePositive(catchUpTimeout, "catchUpTimeout");
    }

    private static void requirePositive(Duration duration, String name) {
        Objects.requireNonNull(duration, name);
        if (duration.isZero() || duration.isNegative()) {
            throw new IllegalArgumentException(name);
        }
    }
}
