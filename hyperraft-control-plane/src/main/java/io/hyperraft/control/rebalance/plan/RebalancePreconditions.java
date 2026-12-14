package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.GroupId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Checks fixed hard dependencies while allowing leadership, term and replication progress to evolve.
 *
 * <p>Only persisted, attributed progress can override an original baseline.
 * Equal member sets with a different configuration index are still a conflict.
 * This scan is evidence at sample time, not a distributed lock across Groups.
 */
public final class RebalancePreconditions {
    private final ControlInventory inventory;
    private final RebalanceObserver observer;

    public RebalancePreconditions(ControlInventory inventory, RebalanceObserver observer) {
        this.inventory = Objects.requireNonNull(inventory);
        this.observer = Objects.requireNonNull(observer);
    }

    public Map<GroupId, RebalanceSnapshot> check(PreparedRebalancePlan plan,
                                                RebalanceProgress progress, RebalanceReadBudget budget) {
        return check(plan, progress, budget, null);
    }

    Map<GroupId, RebalanceSnapshot> check(PreparedRebalancePlan plan,
                                         RebalanceProgress progress, RebalanceReadBudget budget,
                                         io.hyperraft.core.governance.AdminStepTicket prepared) {
        for (;;) {
            try {
                return scan(plan, progress, budget, prepared);
            } catch (RebalancePlanFailure unavailable) {
                if (unavailable.reason() != RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE) {
                    throw unavailable;
                }
                // Election and propagation can briefly prevent a coherent read.
                // Only observations repeat, within the same stage and attempt limits.
                budget.pause();
            }
        }
    }

    private Map<GroupId, RebalanceSnapshot> scan(PreparedRebalancePlan plan,
                                                 RebalanceProgress progress, RebalanceReadBudget budget,
                                                 io.hyperraft.core.governance.AdminStepTicket prepared) {
        local(plan);
        budget.observe();
        var result = new LinkedHashMap<GroupId, RebalanceSnapshot>();
        for (var original : plan.dependencies().groups()) {
            var current = observer.sample(new GroupId(original.groupId()), budget);
            compareGroup(group(plan, progress, original.groupId()), current.dependency());
            for (var node : current.nodes().values()) {
                boolean preparedNode = prepared != null
                        && prepared.action() != io.hyperraft.core.governance.AdminStepAction.MEMBERSHIP
                        && prepared.groupId().equals(node.groupId()) && prepared.issuerNodeId().equals(node.nodeId())
                        && prepared.issuerIncarnation().equals(node.nodeIncarnation())
                        && prepared.expectedVersions().equals(node.hosting());
                var expected = hosting(plan, progress, node.nodeId().value());
                if (!expected.equals(node.hosting().version())) {
                    throw RebalancePlanFailure.changed(new RebalanceConflict(RebalanceConflict.Kind.NODE,
                            node.nodeId().value(), "hostingVersion", expected.catalogEpoch() + ":" + expected.catalogRevision(),
                            node.hosting().version().catalogEpoch() + ":" + node.hosting().version().catalogRevision()));
                }
                if (node.cleanupPending() || node.hostingBlocked() && !preparedNode) {
                    throw RebalancePlanFailure.changed(new RebalanceConflict(RebalanceConflict.Kind.NODE,
                            node.nodeId().value(), "hostingAdmission", "AVAILABLE",
                            node.cleanupPending() ? "CLEANUP_PENDING" : "BLOCKED"));
                }
            }
            result.put(new GroupId(original.groupId()), current);
        }
        local(plan);
        return Map.copyOf(result);
    }

    public void local(PreparedRebalancePlan plan) {
        requireEqual(RebalanceConflict.Kind.POLICY, "planner", "version", plan.plannerVersion(),
                RebalancePlanBuilder.PLANNER_VERSION);
        requireEqual(RebalanceConflict.Kind.POLICY, "policy", "version", plan.policyVersion(),
                RebalanceInventoryFacts.policyVersion(inventory));
        requireEqual(RebalanceConflict.Kind.INVENTORY, "inventory", "digest",
                plan.dependencies().inventoryDigest(), RebalanceInventoryFacts.digest(inventory));
        if (!plan.dependencies().completeInventory() || !inventory.completeGroupInventory()) {
            throw RebalancePlanFailure.changed(new RebalanceConflict(RebalanceConflict.Kind.INVENTORY,
                    "inventory", "complete", "true", "false"));
        }
    }

    static PreparedRebalancePlan.GroupDependency group(PreparedRebalancePlan plan,
                                                       RebalanceProgress progress, String id) {
        return progress.groups().stream().filter(value -> value.groupId().equals(id)).findFirst()
                .orElseGet(() -> plan.dependencies().groups().stream().filter(value -> value.groupId().equals(id))
                        .findFirst().orElseThrow(() -> changed()));
    }

    static HostingVersion hosting(PreparedRebalancePlan plan, RebalanceProgress progress, String node) {
        return progress.nodes().stream().filter(value -> value.nodeId().equals(node))
                .map(RebalanceProgress.NodeVersion::version).findFirst()
                .orElseGet(() -> plan.dependencies().nodes().stream().filter(value -> value.nodeId().equals(node))
                        .map(PreparedRebalancePlan.NodeDependency::hostingVersion).findFirst().orElseThrow(() -> changed()));
    }

    static void compareGroup(PreparedRebalancePlan.GroupDependency expected,
                             PreparedRebalancePlan.GroupDependency actual) {
        requireEqual(RebalanceConflict.Kind.GROUP, expected.groupId(), "groupId", expected.groupId(), actual.groupId());
        requireEqual(RebalanceConflict.Kind.GROUP, expected.groupId(), "configurationLogIndex",
                Long.toString(expected.configurationLogIndex()), Long.toString(actual.configurationLogIndex()));
        requireEqual(RebalanceConflict.Kind.GROUP, expected.groupId(), "membershipDigest",
                expected.membershipDigest(), actual.membershipDigest());
        requireEqual(RebalanceConflict.Kind.GROUP, expected.groupId(), "hostedDigest",
                RebalanceConflict.fingerprint(expected.hosted()), RebalanceConflict.fingerprint(actual.hosted()));
    }

    private static void requireEqual(RebalanceConflict.Kind kind, String resource, String field,
                                     String expected, String actual) {
        if (!expected.equals(actual)) {
            throw RebalancePlanFailure.changed(new RebalanceConflict(kind, resource, field, expected, actual));
        }
    }

    private static RebalancePlanFailure changed() {
        return new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
    }
}
