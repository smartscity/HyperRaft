package io.hyperraft.control.rebalance.plan;

/**
 * Immutable, reviewed execution bounds; candidate expiry never cancels an accepted attempt.
 *
 * <p>The first implementation executes Groups sequentially. Recovery has its
 * own fixed 30-second/20-observation budget and does not renew transfer permits.
 */
public record RebalancePlanBudget(long totalMillis, long stallMillis, int observationsPerStage,
                                  int concurrentGroups, long ttlMillis) {
    public static final RebalancePlanBudget DEFAULT =
            new RebalancePlanBudget(30 * 60_000L, 60_000L, 20, 1, 5 * 60_000L);

    public RebalancePlanBudget {
        if (totalMillis < 1 || totalMillis > 24 * 60 * 60_000L
                || stallMillis < 1 || stallMillis > totalMillis
                || observationsPerStage < 1 || observationsPerStage > 20
                || concurrentGroups != 1 || ttlMillis < 1 || ttlMillis > 30 * 60_000L) {
            throw new IllegalArgumentException("invalid Rebalance plan budget");
        }
    }
}
