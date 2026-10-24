package io.hyperraft.control.rebalance.plan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * Computes count deltas and temporary hosting peaks from one fixed sequential plan.
 *
 * <p>Counts include unselected Groups. A temporary replica is counted before
 * cleanup, and each completed Group contributes to the next Group's baseline.
 * These predictions are not a cross-Group transaction or measured traffic cost.
 */
public final class RebalancePlanEffects {
    private RebalancePlanEffects() {}

    public static List<PreparedRebalancePlan.NodeEffect> predict(
            PreparedRebalancePlan.Dependencies dependencies,
            List<String> order, List<PreparedRebalancePlan.GroupTarget> targets) {
        List<PreparedRebalancePlan.NodeEffect> result = new ArrayList<>();
        for (var node : dependencies.nodes()) {
            long voters = node.voters();
            long learners = node.learners();
            long hosted = node.hosted();
            long peak = hosted;
            for (String id : order) {
                var before = dependencies.groups().stream().filter(group -> group.groupId().equals(id))
                        .findFirst().orElse(null);
                var after = targets.stream().filter(group -> group.groupId().equals(id))
                        .findFirst().orElseThrow();
                if (before == null) {
                    // Incomplete drafts have no defensible change prediction.
                    continue;
                }
                var nextHosted = new HashSet<>(after.voters());
                nextHosted.addAll(after.learners());
                if (nextHosted.contains(node.nodeId()) && !before.hosted().contains(node.nodeId())) {
                    peak = Math.max(peak, hosted + 1);
                }
                voters += count(after.voters(), node.nodeId()) - count(before.voters(), node.nodeId());
                learners += count(after.learners(), node.nodeId()) - count(before.learners(), node.nodeId());
                hosted += (nextHosted.contains(node.nodeId()) ? 1 : 0)
                        - count(before.hosted(), node.nodeId());
                peak = Math.max(peak, hosted);
            }
            result.add(new PreparedRebalancePlan.NodeEffect(node.nodeId(),
                    node.voters(), voters, voters - node.voters(),
                    node.learners(), learners, learners - node.learners(),
                    node.hosted(), hosted, hosted - node.hosted(), peak));
        }
        return List.copyOf(result);
    }

    private static int count(List<String> members, String node) {
        return members.contains(node) ? 1 : 0;
    }
}
