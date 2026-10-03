package io.hyperraft.control.placement;

import java.util.Objects;

/**
 * Reviewable result counts for successful, constraint-compliant placement.
 *
 * <p>Target distribution counts only requested Groups. Projected distribution
 * also includes current load of Groups outside this planning request.
 */
public record PlacementDiagnostics(int eligibleNodes, int groupCount,
                                   long targetReplicaAssignments,
                                   NodeDistribution targetDistribution,
                                   NodeDistribution projectedDistribution,
                                   PlacementMovement movement,
                                   boolean failureDomainMetadataAvailable,
                                   int voterDomainDegradedGroups,
                                   int replicaDomainDegradedGroups) {
    public PlacementDiagnostics {
        Objects.requireNonNull(targetDistribution, "targetDistribution");
        Objects.requireNonNull(projectedDistribution, "projectedDistribution");
        Objects.requireNonNull(movement, "movement");
        if (eligibleNodes < 5 || groupCount < 0
                || targetReplicaAssignments != (long) groupCount * 5
                || voterDomainDegradedGroups < 0 || replicaDomainDegradedGroups < 0) {
            throw new IllegalArgumentException("invalid placement diagnostics");
        }
    }
}
