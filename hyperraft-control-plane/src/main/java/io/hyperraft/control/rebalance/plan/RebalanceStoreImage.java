package io.hyperraft.control.rebalance.plan;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Validates the single authoritative root of plan binding and active Group exclusion.
 */
record RebalanceStoreImage(String clusterId, UUID storeId, long imageRevision,
                           List<RebalancePlanIndex> plans, List<RebalanceExecutionIntent> operations) {
    RebalanceStoreImage {
        io.hyperraft.core.governance.CanonicalGovernanceEncoding.identity(clusterId);
        Objects.requireNonNull(storeId);
        plans = List.copyOf(plans);
        operations = List.copyOf(operations);
        if (imageRevision < 0 || plans.size() > 1000 || operations.size() > 128
                || plans.stream().map(RebalancePlanIndex::planId).distinct().count() != plans.size()
                || operations.stream().map(RebalanceExecutionIntent::operationId).distinct().count() != operations.size()) {
            throw new IllegalArgumentException("S2 root exceeds identity or capacity bounds");
        }
        var createKeys = new HashSet<List<String>>();
        var executeKeys = new HashSet<List<String>>();
        var guards = new HashSet<String>();
        for (var plan : plans) {
            if (!createKeys.add(List.of(plan.creatorId(), plan.createKeyHash()))) {
                throw new IllegalArgumentException("duplicate plan creation key");
            }
            long bindings = operations.stream().filter(operation -> operation.planId().equals(plan.planId())
                    && operation.operationId().equals(plan.operationId())).count();
            if (bindings != (plan.operationId() == null ? 0 : 1)) {
                throw new IllegalArgumentException("plan binding has no exact operation");
            }
        }
        for (var operation : operations) {
            var plan = plans.stream().filter(value -> value.planId().equals(operation.planId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("operation has no plan"));
            if (!operation.operationId().equals(plan.operationId()) || !operation.planDigest().equals(plan.digest())
                    || !executeKeys.add(List.of(operation.principalId(), operation.executeKeyHash()))
                    || operation.guardedGroup() != null && !guards.add(operation.guardedGroup())) {
                throw new IllegalArgumentException("conflicting S2 execution identity or guard");
            }
        }
        if (plans.stream().mapToLong(RebalancePlanIndex::blobBytes).sum() > 1024L * 1024 * 1024) {
            throw new IllegalArgumentException("S2 blob space exhausted");
        }
    }

    RebalanceStoreImage next(List<RebalancePlanIndex> nextPlans, List<RebalanceExecutionIntent> nextOperations) {
        return new RebalanceStoreImage(clusterId, storeId, Math.incrementExact(imageRevision), nextPlans, nextOperations);
    }
}
