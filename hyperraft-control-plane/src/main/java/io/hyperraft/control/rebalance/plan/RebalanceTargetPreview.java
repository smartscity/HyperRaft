package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.topology.ThreeZonePolicy;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Projects the hosting effects and admission blockers of one fixed target.
 *
 * <p>A protected path has one old and one new Voter in each named zone.
 * Pairing replacements within that zone preserves every intermediate side
 * of Joint consensus in any order. Execution rechecks the actual pair.
 */
record RebalanceTargetPreview(PreparedRebalancePlan.GroupTarget target, List<String> blockers) {
    static RebalanceTargetPreview project(GroupId group, RebalanceSnapshot snapshot,
                                          GroupPlacementTarget placement, Optional<ThreeZonePolicy> protection,
                                          int transferBudget) {
        var blockers = new ArrayList<String>();
        var before = snapshot == null ? null : snapshot.dependency();
        List<String> voters;
        List<String> learners;
        if (placement == null) {
            // A blocked draft carries the last observed roles without inventing a target.
            voters = before == null ? List.of() : before.voters();
            learners = before == null ? List.of() : before.learners();
        } else {
            voters = ids(placement.voters());
            learners = ids(placement.learners());
        }
        var hosted = before == null ? Set.<String>of() : Set.copyOf(before.hosted());
        var desired = new HashSet<>(voters);
        desired.addAll(learners);
        var prepare = new HashSet<>(desired);
        prepare.removeAll(hosted);
        var cleanup = new HashSet<>(hosted);
        cleanup.removeAll(desired);
        var peak = new HashSet<>(desired);
        peak.addAll(hosted);

        if (!prepare.isEmpty() && (snapshot == null || snapshot.leader().genesis() == null)) {
            blockers.add("GENESIS_EVIDENCE_UNAVAILABLE:" + group.value());
        }
        if (before != null && before.leader() != null && !voters.contains(before.leader()) && transferBudget == 0) {
            blockers.add("LEADER_TRANSFER_PERMISSION_REQUIRED:" + group.value());
        }
        protection.ifPresent(policy -> checkCoverage(group, snapshot, placement, policy, blockers));
        var permission = new PreparedRebalancePlan.TransferPermission(transferBudget,
                transferBudget == 0 ? List.of() : RebalancePlanRequest.identities(voters));
        var target = new PreparedRebalancePlan.GroupTarget(group.value(), voters, learners,
                List.copyOf(prepare), List.copyOf(cleanup), permission, peak.size(),
                transferBudget == 0 ? "NO_PLANNED_TRANSFER" : "CONDITIONAL_SINGLE_ELECTION_PAUSE",
                PreparedRebalancePlan.Estimate.unknown());
        return new RebalanceTargetPreview(target, List.copyOf(blockers));
    }

    private static void checkCoverage(GroupId group, RebalanceSnapshot snapshot,
                                      GroupPlacementTarget placement, ThreeZonePolicy policy,
                                      List<String> blockers) {
        if (snapshot != null) {
            var current = snapshot.leader().membership().configuration();
            if (!policy.accepts(current.voters(), current.learners())) {
                blockers.add("CURRENT_THREE_ZONE_POLICY_VIOLATION:" + group.value());
            }
        }
        if (placement != null && !policy.accepts(placement.voters(), placement.learners())) {
            blockers.add("TARGET_THREE_ZONE_POLICY_VIOLATION:" + group.value());
        }
    }

    private static List<String> ids(Set<NodeId> values) {
        return values.stream().map(NodeId::value).toList();
    }
}
