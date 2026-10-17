package io.hyperraft.control.api;

import io.hyperraft.control.group.GroupView;
import io.hyperraft.control.group.SnapshotView;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.placement.PlacementPlan;
import io.hyperraft.control.rebalance.RebalanceStatus;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.JointMembership;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Explicit Admin JSON projection; protocol and domain objects never serialize directly.
 */
final class AdminApiViews {
    private AdminApiViews() {}

    static Map<String, Object> group(GroupView view) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", view.groupId().value());
        out.put("leader", view.leader() == null ? null : view.leader().value());
        out.put("membershipKind", view.membership().configuration()
                instanceof JointMembership ? "JOINT" : "STABLE");
        out.put("voters", nodes(view.membership().configuration().voters()));
        out.put("learners", nodes(view.membership().configuration().learners()));
        out.put("membershipIndex", view.membership().configurationLogIndex());
        out.put("commitIndex", view.commitIndex());
        out.put("term", view.term());
        out.put("appliedIndex", view.appliedIndex());
        out.put("hostedNodes", nodes(view.hostedNodes()));
        out.put("replicas", view.replicas().values().stream()
                .sorted(Comparator.comparing(replica -> replica.nodeId().value()))
                .map(replica -> Map.of("nodeId", replica.nodeId().value(),
                        "available", replica.available(), "hosted", replica.hosted(),
                        "matchIndex", replica.matchIndex())).toList());
        out.put("membershipChangeInProgress", view.membershipChangeInProgress());
        return out;
    }

    static Map<String, Object> snapshot(SnapshotView view) {
        return Map.of("present", view.present(),
                "lastIncludedIndex", view.lastIncludedIndex(),
                "lastIncludedTerm", view.lastIncludedTerm(),
                "payloadBytes", view.payloadBytes());
    }

    static Map<String, Object> placement(PlacementPlan plan, int offset, int limit,
                                         GroupId groupId) {
        List<GroupPlacementTarget> selected = groupId == null
                ? List.copyOf(plan.targets().values())
                : List.of(plan.targets().get(groupId));
        return Map.of("targets", selected.stream()
                        .skip(offset).limit(limit).map(AdminApiViews::target).toList(),
                "offset", offset, "limit", limit, "total", selected.size(),
                "eligibleNodes", plan.diagnostics().eligibleNodes(),
                "groupCount", plan.diagnostics().groupCount(),
                "targetReplicaAssignments",
                plan.diagnostics().targetReplicaAssignments(),
                "voterDomainDegradedGroups",
                plan.diagnostics().voterDomainDegradedGroups(),
                "replicaDomainDegradedGroups",
                plan.diagnostics().replicaDomainDegradedGroups());
    }

    static Map<String, Object> target(GroupPlacementTarget target) {
        return Map.of("groupId", target.groupId().value(),
                "voters", nodes(target.voters()),
                "learners", nodes(target.learners()));
    }

    static Map<String, Object> rebalance(RebalanceStatus status) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target", target(status.target()));
        out.put("phase", status.phase().name());
        out.put("lastError", status.lastError() == null ? null
                : status.lastError().name());
        out.put("actual", status.actual() == null ? null
                : Map.of("leader", status.actual().leader() == null ? ""
                        : status.actual().leader().value(),
                        "hostedNodes", nodes(status.actual().hostedNodes()),
                        "commitIndex", status.actual().commitIndex()));
        return out;
    }

    static Map<String, Object> operation(OperationView view) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("operationId", view.id().value().toString());
        out.put("type", view.type().name());
        out.put("resource", resource(view.resource()));
        out.put("principalId", view.principalId());
        out.put("submittedAt", view.submittedAt().toString());
        out.put("updatedAt", view.updatedAt().toString());
        out.put("status", view.status().name());
        out.put("result", view.result());
        out.put("failureCode", view.failureCode() == null ? null
                : view.failureCode().name());
        out.put("groupsTotal", view.groupsTotal());
        out.put("groupsCompleted", view.groupsCompleted());
        out.put("groupsBlocked", view.groupsBlocked());
        return out;
    }

    static Map<String, Object> history(io.hyperraft.control.operation.OperationHistory history) {
        return Map.of("discardedEvents", history.discardedEvents(),
                "recovered", history.recovered(),
                "events", history.events().stream().map(event -> {
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("sequence", event.sequence());
                    out.put("at", event.at().toString());
                    out.put("kind", event.kind().name());
                    out.put("status", event.status().name());
                    out.put("groupId", event.groupId() == null ? null : event.groupId().value());
                    out.put("phase", event.phase() == null ? null : event.phase().name());
                    out.put("failureCode", event.failureCode() == null ? null : event.failureCode().name());
                    out.put("groupsTotal", event.groupsTotal());
                    out.put("groupsCompleted", event.groupsCompleted());
                    out.put("groupsBlocked", event.groupsBlocked());
                    return out;
                }).toList());
    }

    static Map<String, Object> resource(ControlResource resource) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("clusterId", resource.clusterId().value());
        switch (resource) {
            case ControlResource.Cluster ignored -> out.put("kind", "CLUSTER");
            case ControlResource.Node node -> {
                out.put("kind", "NODE");
                out.put("nodeId", node.nodeId().value());
            }
            case ControlResource.Group group -> {
                out.put("kind", "GROUP");
                out.put("groupId", group.groupId().value());
            }
        }
        return out;
    }

    static List<String> nodes(Set<NodeId> nodes) {
        return nodes.stream().map(NodeId::value).sorted().toList();
    }
}
