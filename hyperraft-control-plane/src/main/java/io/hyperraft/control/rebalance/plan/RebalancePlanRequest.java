package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/**
 * Normalized exact scope and planner constraints, never browser-selected target members.
 */
public record RebalancePlanRequest(List<String> groupIds, Constraints constraints,
                                   int maxTransfersPerGroup, RebalancePlanBudget executionBudget) {
    public RebalancePlanRequest {
        groupIds = identities(groupIds);
        if (groupIds.isEmpty() || groupIds.size() > 128 || maxTransfersPerGroup < 0 || maxTransfersPerGroup > 1) {
            throw new IllegalArgumentException("invalid plan scope or transfer permission");
        }
        Objects.requireNonNull(constraints);
        Objects.requireNonNull(executionBudget);
    }

    /**
     * Supported hard Node restrictions; failure-domain topology remains separately owned.
     */
    public record Constraints(List<String> allowedNodes, List<String> excludedNodes) {
        public static final Constraints NONE = new Constraints(List.of(), List.of());

        public Constraints {
            allowedNodes = identities(allowedNodes);
            excludedNodes = identities(excludedNodes);
        }
    }

    static List<String> identities(List<String> values) {
        Objects.requireNonNull(values);
        if (values.size() > 10_000 || new HashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException("invalid identity collection");
        }
        values.forEach(CanonicalGovernanceEncoding::identity);
        return values.stream().sorted((left, right) -> Arrays.compareUnsigned(
                left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8))).toList();
    }
}
