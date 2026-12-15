package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.hyperraft.control.rebalance.plan.RebalanceAttempt;
import io.hyperraft.control.rebalance.plan.RebalancePlanBudget;
import io.hyperraft.control.rebalance.plan.RebalancePlanControl;
import io.hyperraft.control.rebalance.plan.RebalancePlanFailure;
import io.hyperraft.control.rebalance.plan.RebalancePlanRequest;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

import static io.hyperraft.control.api.AdminRequest.missing;
import static io.hyperraft.control.api.AdminRequestBody.fields;
import static io.hyperraft.control.api.AdminResponse.ok;

/**
 * Adapts the closed S2 request schema to version-bound plan and recovery admission.
 *
 * <p>HTTP owns authentication and bounded JSON parsing. This adapter validates
 * exact fields before invoking Control; it never accepts target members or
 * browser-supplied evidence and never repeats a remote business command.
 */
@RequiredArgsConstructor
final class RebalanceApi {
    private final RebalancePlanControl control;
    private final AuthorizationPolicy authorization;

    /**
     * Rejects unbound writes in governed mode after checking the original
     * resource permission. Legacy mode delegates admission to the operation owner.
     */
    void requireLegacyAllowed(ControlPrincipal principal, Permission permission, ControlResource resource) {
        if (control != null) {
            authorization.require(principal, permission, resource);
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.UPGRADE_REQUIRED);
        }
    }

    AdminResponse plans(AdminRequest request) throws IOException {
        if (control == null) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CAPABILITY_NOT_AVAILABLE);
        }
        var method = request.method();
        var path = request.path();
        var query = request.query();
        var principal = request.principal();
        JsonNode body = method.equals("POST") ? request.body() : null;
        String key = method.equals("POST") ? request.idempotencyKey() : null;
        if (path.size() < 2 || !path.get(1).equals("plans")) {
            throw missing();
        }
        if (path.size() == 2 && method.equals("POST") && query.isEmpty()) {
            var plan = control.preview(principal, planRequest(body), key);
            return new AdminResponse(201, RebalanceApiViews.plan(plan, control.binding(principal, plan.planId())));
        }
        if (path.size() < 3) {
            throw missing();
        }
        UUID id = uuid(path.get(2));
        if (path.size() == 3 && method.equals("GET") && query.isEmpty()) {
            return ok(RebalanceApiViews.plan(control.plan(principal, id), control.binding(principal, id)));
        }
        if (path.size() != 4) {
            throw missing();
        }
        if (path.get(3).equals("execute") && method.equals("POST") && query.isEmpty()) {
            fields(body, Set.of("planRevision", "digest"));
            // execute handles authorization, digest validation and the durable
            // once-only binding. The receipt identifies whether it was already bound.
            var result = control.executeReceipt(principal, id, text(body, "digest"), number(body, "planRevision"), key);
            return new AdminResponse(result.newlyAdmitted() ? 202 : 200,
                    detail(principal, result.operation().operationId()));
        }
        if (!method.equals("GET")) {
            throw missing();
        }
        pageQuery(query, false);
        var plan = control.plan(principal, id);
        return switch (path.get(3)) {
            case "groups" -> ok(RebalanceApiViews.planGroups(plan, offset(query), limit(query)));
            case "nodes" -> ok(RebalanceApiViews.planNodes(plan, offset(query), limit(query)));
            default -> throw missing();
        };
    }

    boolean owns(String id) {
        return control != null && control.contains(UUID.fromString(id));
    }

    private Object detail(ControlPrincipal principal, UUID id) {
        var operation = control.get(principal, id);
        return RebalanceApiViews.detail(operation, control.operationPlan(principal, id), control.active(id));
    }

    /**
     * Preserves the versioned cancellation contract even for legacy clients
     * that send a DELETE without a body or mutation key.
     */
    AdminResponse operation(AdminRequest request) throws IOException {
        var method = request.method();
        var path = request.path();
        var query = request.query();
        var principal = request.principal();
        boolean mutation = method.equals("POST") || method.equals("DELETE");
        if (method.equals("DELETE") && !request.hasMutationHeaders()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.UPGRADE_REQUIRED);
        }
        JsonNode body = mutation ? request.body() : null;
        String key = mutation ? request.idempotencyKey() : null;
        UUID id = uuid(path.get(1));
        if (path.size() == 2 && method.equals("GET") && query.isEmpty()) {
            return ok(detail(principal, id));
        }
        if (path.size() == 2 && method.equals("DELETE") && query.isEmpty()) {
            if (body == null || !body.has("expectedOperationRevision")) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.UPGRADE_REQUIRED);
            }
            fields(body, Set.of("expectedOperationRevision"));
            control.cancel(principal, id, number(body, "expectedOperationRevision"), key);
            return ok(detail(principal, id));
        }
        if (path.size() == 3 && path.get(2).equals("rebalance-recovery") && method.equals("POST") && query.isEmpty()) {
            fields(body, Set.of("action", "expectedOperationRevision"));
            control.recover(principal, id, RebalanceAttempt.Mode.valueOf(text(body, "action")),
                    number(body, "expectedOperationRevision"), key);
            var operation = control.get(principal, id);
            var result = RebalanceApiViews.detail(operation, control.operationPlan(principal, id), control.active(id));
            try {
                result.put("requestedRecoveryAttempt", RebalanceApiViews.attempt(control.recoveryReceipt(principal, id, key)));
            } catch (RebalancePlanFailure missingReceipt) {
                if (missingReceipt.reason() != RebalancePlanFailure.Reason.NOT_FOUND || !operation.released()) {
                    throw missingReceipt;
                }
                // A terminal operation is a read-only no-op for a fresh recovery key.
                return ok(result);
            }
            return new AdminResponse(202, result);
        }
        if (path.size() == 4 && path.get(2).equals("rebalance") && path.get(3).equals("groups") && method.equals("GET")) {
            pageQuery(query, true);
            var operation = control.get(principal, id);
            if (query.containsKey("operationRevision") && decimal(query.get("operationRevision")) != operation.revision()) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.VIEW_CHANGED, operation.revision());
            }
            return ok(RebalanceApiViews.operationGroups(operation, control.operationPlan(principal, id),
                    offset(query), limit(query)));
        }
        throw missing();
    }

    private static RebalancePlanRequest planRequest(JsonNode body) {
        fields(body, Set.of("groupIds", "constraints", "transferPolicy", "executionBudget"));
        var constraints = RebalancePlanRequest.Constraints.NONE;
        if (body.has("constraints")) {
            var value = body.get("constraints");
            fields(value, Set.of("allowedNodes", "excludedNodes"));
            constraints = new RebalancePlanRequest.Constraints(optionalStrings(value, "allowedNodes"),
                    optionalStrings(value, "excludedNodes"));
        }
        int transfers = 1;
        if (body.has("transferPolicy")) {
            var value = body.get("transferPolicy");
            fields(value, Set.of("maxTransfersPerGroup"));
            transfers = integer(number(value, "maxTransfersPerGroup"));
        }
        var budget = RebalancePlanBudget.DEFAULT;
        if (body.has("executionBudget")) {
            var value = body.get("executionBudget");
            fields(value, Set.of("totalMillis", "stallMillis", "observationsPerStage", "concurrentGroups", "ttlMillis"));
            budget = new RebalancePlanBudget(optional(value, "totalMillis", budget.totalMillis()),
                    optional(value, "stallMillis", budget.stallMillis()),
                    integer(optional(value, "observationsPerStage", budget.observationsPerStage())),
                    integer(optional(value, "concurrentGroups", budget.concurrentGroups())),
                    optional(value, "ttlMillis", budget.ttlMillis()));
        }
        return new RebalancePlanRequest(strings(body.get("groupIds")), constraints, transfers, budget);
    }

    private static String text(JsonNode value, String name) {
        var field = value.get(name);
        if (field == null || !field.isTextual() || field.textValue().isBlank()) {
            throw new IllegalArgumentException("expected S2 string");
        }
        return field.textValue();
    }

    private static long number(JsonNode value, String name) {
        return decimal(text(value, name));
    }

    private static long optional(JsonNode value, String name, long fallback) {
        return value.has(name) ? number(value, name) : fallback;
    }

    private static long decimal(String value) {
        if (!value.matches("0|[1-9][0-9]{0,18}")) {
            throw new IllegalArgumentException("expected canonical nonnegative decimal");
        }
        return Long.parseLong(value);
    }

    private static List<String> optionalStrings(JsonNode value, String name) {
        return value.has(name) ? strings(value.get(name)) : List.of();
    }

    private static List<String> strings(JsonNode values) {
        if (values == null || !values.isArray()) {
            throw new IllegalArgumentException("expected identity list");
        }
        var result = new ArrayList<String>();
        values.forEach(value -> {
            if (!value.isTextual()) {
                throw new IllegalArgumentException("expected identity string");
            }
            result.add(value.textValue());
        });
        return List.copyOf(result);
    }

    private static void pageQuery(Map<String, String> query, boolean operation) {
        var allowed = operation ? Set.of("offset", "limit", "operationRevision") : Set.of("offset", "limit");
        if (!allowed.containsAll(query.keySet())) {
            throw new IllegalArgumentException("unknown S2 query");
        }
    }

    private static int integer(long value) {
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("S2 integer overflow");
        }
        return (int) value;
    }

    private static int offset(Map<String, String> query) {
        return integer(decimal(query.getOrDefault("offset", "0")));
    }

    private static int limit(Map<String, String> query) {
        return integer(decimal(query.getOrDefault("limit", "50")));
    }

    private static UUID uuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) {
            throw new IllegalArgumentException("noncanonical UUID");
        }
        return id;
    }
}
