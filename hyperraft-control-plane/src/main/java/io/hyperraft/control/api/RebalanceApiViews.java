package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.operation.*;
import io.hyperraft.control.rebalance.plan.*;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Projects persisted S2 plans and evidence into bounded, decimal-safe public views.
 *
 * <p>No ticket, mutable protocol owner, or caller-supplied evidence is exposed.
 * Historical outcomes remain distinct from present permission to close a plan.
 */
final class RebalanceApiViews {
    private static final ObjectMapper JSON = new ObjectMapper();

    private RebalanceApiViews() {}

    static Map<String, Object> plan(PreparedRebalancePlan plan, java.util.UUID bound) {
        var out = new LinkedHashMap<String, Object>();
        out.put("schemaVersion", "1");
        out.put("planId", plan.planId().toString());
        out.put("planRevision", Long.toString(plan.planRevision()));
        out.put("digest", RebalancePlanCodec.digest(plan));
        out.put("clusterId", plan.clusterId());
        out.put("creatorId", plan.creatorId());
        out.put("createdAt", Long.toString(plan.createdAt()));
        out.put("expiresAt", Long.toString(plan.expiresAt()));
        out.put("scope", plan.scope());
        out.put("groupOrder", plan.groupOrder());
        out.put("plannerVersion", plan.plannerVersion());
        out.put("policyVersion", plan.policyVersion());
        out.put("constraints", decimal(plan.constraints()));
        out.put("executionBudget", decimal(plan.executionBudget()));
        out.put("eligibility", plan.eligibility().name());
        out.put("blockers", plan.blockers());
        out.put("groupCount", Integer.toString(plan.scope().size()));
        out.put("nodeCount", Integer.toString(plan.effects().size()));
        out.put("completeInventory", plan.dependencies().completeInventory());
        out.put("inventoryDigest", plan.dependencies().inventoryDigest());
        out.put("operationId", bound == null ? null : bound.toString());
        out.put("migrationEstimate", decimal(PreparedRebalancePlan.Estimate.unknown()));
        return out;
    }

    static Map<String, Object> planGroups(PreparedRebalancePlan plan, int offset, int limit) {
        return page(plan.targets().stream().map(target -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("groupId", target.groupId());
            row.put("before", decimal(plan.dependencies().groups().stream()
                    .filter(group -> group.groupId().equals(target.groupId())).findFirst().orElse(null)));
            row.put("target", decimal(target));
            return row;
        }).toList(), offset, limit);
    }

    static Map<String, Object> planNodes(PreparedRebalancePlan plan, int offset, int limit) {
        return page(plan.effects().stream().map(effect -> Map.of(
                "effect", decimal(effect), "dependency", decimal(plan.dependencies().nodes().stream()
                        .filter(node -> node.nodeId().equals(effect.nodeId())).findFirst().orElseThrow())))
                .toList(), offset, limit);
    }

    static OperationView operation(RebalanceExecutionIntent operation, PreparedRebalancePlan plan) {
        ControlResource scope = plan.scope().size() == 1
                ? new ControlResource.Group(new ClusterId(plan.clusterId()), new GroupId(plan.scope().getFirst()))
                : new ControlResource.Cluster(new ClusterId(plan.clusterId()));
        var status = switch (operation.status()) {
            case RUNNING -> operation.cancellation() != null
                    && operation.cancellation().attemptId().equals(operation.attempt().attemptId())
                    ? OperationStatus.CANCEL_REQUESTED : OperationStatus.RUNNING;
            case COMPLETED -> OperationStatus.SUCCEEDED;
            case CLOSED -> OperationStatus.CANCELLED;
            case INDETERMINATE -> OperationStatus.INDETERMINATE;
            case PAUSED, REPLAN_REQUIRED -> OperationStatus.FAILED;
        };
        return new OperationView(new OperationId(operation.operationId()), OperationType.REBALANCE, scope,
                operation.principalId(), Instant.ofEpochMilli(operation.createdAt()), Instant.ofEpochMilli(operation.updatedAt()),
                status, operation.reason(), null, plan.scope().size(), operation.groupIndex(),
                operation.released() || operation.status() == RebalanceExecutionIntent.Status.RUNNING ? 0 : 1);
    }

    static Map<String, Object> detail(RebalanceExecutionIntent operation, PreparedRebalancePlan plan, boolean active) {
        var out = new LinkedHashMap<>(AdminApiViews.operation(operation(operation, plan)));
        out.put("groupsTotal", Integer.toString(plan.scope().size()));
        out.put("groupsCompleted", Integer.toString(operation.groupIndex()));
        out.put("groupsBlocked", operation.released() || active ? "0" : "1");
        var detail = new LinkedHashMap<String, Object>();
        detail.put("planId", operation.planId().toString());
        detail.put("planDigest", operation.planDigest());
        detail.put("operationRevision", Long.toString(operation.revision()));
        detail.put("executionAttemptId", operation.attempt().attemptId().toString());
        detail.put("phase", operation.released() ? "FINISHED" : active ? "EXECUTING"
                : operation.stage().safeToClose() ? "READY_TO_RESUME" : "NEEDS_RECONCILIATION");
        if (operation.status() == RebalanceExecutionIntent.Status.REPLAN_REQUIRED) {
            detail.put("phase", "REPLAN_REQUIRED");
        }
        detail.put("status", operation.status().name());
        detail.put("reason", operation.reason());
        detail.put("conflict", operation.conflict());
        detail.put("currentGroup", operation.guardedGroup());
        detail.put("admission", operation.released() ? "RELEASED" : "HELD");
        detail.put("historicalOutcome", historicalOutcome(operation));
        detail.put("unresolvedStep", step(operation.stage()));
        long incomplete = plan.scope().stream().filter(group -> affected(operation, group)
                && !operation.progress().completedGroups().contains(group)
                && !group.equals(operation.guardedGroup())).count();
        detail.put("groupCounts", Map.of("completed", Integer.toString(operation.groupIndex()),
                "current", operation.guardedGroup() == null ? "0" : "1", "incomplete", Long.toString(incomplete),
                "notStarted", Long.toString(Math.max(0, plan.scope().size() - operation.groupIndex()
                        - (operation.guardedGroup() == null ? 0 : 1) - incomplete))));
        detail.put("recovery", Map.of("actions", operation.released() || active ? List.of()
                        : operation.stage().safeToClose() ? unknownAdmin(operation.stage())
                                ? List.of("CHECK", "RETIRE", "CLOSE") : List.of("CHECK", "RETIRE", "RESUME", "CLOSE")
                        : List.of("CHECK", "RETIRE"),
                "attempt", attempt(operation.attempt()), "active", active,
                "requiresFreshEvidence", !operation.stage().safeToClose()));
        detail.put("transferConsumedGroups", operation.progress().transferConsumedGroups());
        detail.put("settledSteps", Long.toString(operation.progress().settledSteps()));
        detail.put("journalUpdatedAt", Long.toString(operation.updatedAt()));
        out.put("rebalance", detail);
        return out;
    }

    static Map<String, Object> operationGroups(RebalanceExecutionIntent operation, PreparedRebalancePlan plan,
                                                int offset, int limit) {
        return page(plan.groupOrder().stream().map(group -> {
            var row = new LinkedHashMap<String, Object>();
            row.put("groupId", group);
            row.put("state", operation.progress().completedGroups().contains(group) ? "COMPLETED"
                    : group.equals(operation.guardedGroup()) ? "CURRENT" : affected(operation, group) ? "INCOMPLETE" : "NOT_STARTED");
            row.put("expected", decimal(plan.target(group)));
            row.put("actual", decimal(operation.progress().groups().stream()
                    .filter(value -> value.groupId().equals(group)).findFirst().orElse(null)));
            row.put("operationRevision", Long.toString(operation.revision()));
            return row;
        }).toList(), offset, limit);
    }

    private static boolean affected(RebalanceExecutionIntent operation, String group) {
        return operation.progress().groups().stream().anyMatch(value -> value.groupId().equals(group))
                || operation.progress().transferConsumedGroups().contains(group)
                || operation.stage() instanceof RebalanceStage.Admin admin
                && admin.step().intent().groupId().value().equals(group);
    }

    static Object attempt(RebalanceAttempt attempt) {
        return Map.of("attemptId", attempt.attemptId().toString(), "number", Long.toString(attempt.number()),
                "mode", attempt.mode().name(), "expectedOperationRevision", Long.toString(attempt.expectedRevision()),
                "startedAt", Long.toString(attempt.startedAt()), "stopsAt", Long.toString(attempt.stopsAt()),
                "elapsedMillis", Long.toString(attempt.elapsedMillis()), "finished", attempt.finished());
    }

    private static Object step(RebalanceStage stage) {
        var result = new LinkedHashMap<String, Object>();
        switch (stage) {
            case RebalanceStage.Ready ignored -> result.put("kind", "READY");
            case RebalanceStage.CatchingUp catching -> {
                result.put("kind", "CATCHING_UP");
                result.put("barrier", Long.toString(catching.barrier()));
                result.put("configurationLogIndex", Long.toString(catching.configurationLogIndex()));
                result.put("receivers", decimal(catching.receivers()));
            }
            case RebalanceStage.Admin admin -> {
                var step = admin.step();
                result.put("kind", "ADMIN_STEP");
                result.put("stepId", step.intent().stepId().toString());
                result.put("action", step.intent().action().name());
                result.put("owner", step.intent().issuerNodeId().value());
                result.put("sendState", step.mayHaveBeenSent() ? "MAY_HAVE_BEEN_SENT" : "NOT_SENT");
                if (step.intent().actionInput() instanceof io.hyperraft.core.governance.AdminStepInput.Membership member) {
                    result.put("change", member.change().name());
                    result.put("target", member.target().value());
                    result.put("source", member.source() == null ? null : member.source().value());
                }
                if (step instanceof RebalanceStep.Settled settled) {
                    result.put("sendState", settled.evidence().owner().outcome() == null ? "FENCED" : "CONFIRMED");
                    result.put("evidenceAt", Long.toString(settled.evidence().observedAt()));
                    result.put("effectState", settled.evidence().owner().effectState().name());
                }
            }
            case RebalanceStage.Transfer transfer -> {
                result.put("kind", "TRANSFER");
                result.put("childOperationId", transfer.childId().toString());
                result.put("target", transfer.target());
                result.put("sendState", transfer.childAbsent() ? "NOT_SENT"
                        : transfer.proof() == null ? "UNKNOWN" : transfer.proof().stage().sendState().name());
            }
        }
        result.put("safeToClose", stage.safeToClose());
        return result;
    }

    private static String historicalOutcome(RebalanceExecutionIntent operation) {
        if (operation.progress().historicalOutcome() == RebalanceProgress.HistoricalOutcome.UNKNOWN) {
            return "UNKNOWN";
        }
        if (operation.stage() instanceof RebalanceStage.Admin admin && admin.step() instanceof RebalanceStep.Settled settled) {
            return settled.evidence().owner().outcome() == null && settled.mayHaveBeenSent() ? "UNKNOWN" : "KNOWN";
        }
        if (operation.stage() instanceof RebalanceStage.Transfer transfer) {
            return transfer.childAbsent() || transfer.proof() != null
                    && transfer.proof().stage().status() != OperationStatus.INDETERMINATE ? "KNOWN" : "UNKNOWN";
        }
        return operation.stage().safeToClose() ? "KNOWN" : "UNKNOWN";
    }

    private static boolean unknownAdmin(RebalanceStage stage) {
        return stage instanceof RebalanceStage.Admin admin
                && admin.step() instanceof RebalanceStep.Settled settled
                && settled.mayHaveBeenSent()
                && settled.evidence().owner().outcome() == null
                && settled.evidence().owner().effectState()
                != io.hyperraft.core.governance.AdminStepObservation.EffectState.NOT_STARTED;
    }

    private static Map<String, Object> page(List<?> values, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("invalid S2 page bounds");
        }
        return Map.of("items", values.stream().skip(offset).limit(limit).toList(),
                "offset", Integer.toString(offset), "limit", Integer.toString(limit), "total", Integer.toString(values.size()));
    }

    private static Object decimal(Object value) {
        return decimalTree(JSON.valueToTree(value));
    }

    private static Object decimalTree(JsonNode value) {
        if (value.isNull()) {
            return null;
        }
        if (value.isBoolean()) {
            return value.booleanValue();
        }
        if (value.isTextual() || value.isIntegralNumber()) {
            return value.asText();
        }
        if (value.isArray()) {
            var array = new ArrayList<>();
            value.forEach(item -> array.add(decimalTree(item)));
            return array;
        }
        var object = new LinkedHashMap<String, Object>();
        value.properties().forEach(entry -> object.put(entry.getKey(), decimalTree(entry.getValue())));
        return object;
    }
}
