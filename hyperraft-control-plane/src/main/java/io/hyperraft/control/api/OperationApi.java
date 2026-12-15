package io.hyperraft.control.api;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;

import static io.hyperraft.control.api.AdminRequest.missing;
import static io.hyperraft.control.api.AdminResponse.ok;

/**
 * Dispatches operation requests to the owner of the persisted identity.
 * Only the list endpoint aggregates independent capabilities.
 */
@RequiredArgsConstructor
final class OperationApi {
    private final ControlApiServices services;
    private final OperationCatalog catalog;
    private final LeadershipApi transfers;
    private final RebalanceApi rebalance;

    /**
     * Resolves S2 ownership first so a legacy cancellation cannot bypass
     * revision and idempotency checks on a governed operation.
     */
    AdminResponse dispatch(AdminRequest request) throws IOException {
        var path = request.path();
        if (path.size() == 1) {
            request.require("GET", 1);
            return list(request);
        }
        if (rebalance.owns(path.get(1))) {
            return rebalance.operation(request);
        }
        if (path.size() == 3) {
            return path.get(2).equals("events") ? events(request) : transfers.action(request);
        }
        if (path.size() != 2) {
            throw missing();
        }
        var principal = request.principal();
        var id = new OperationId(UUID.fromString(path.get(1)));
        if (transfers.contains(id.value())) {
            return switch (request.method()) {
                case "GET" -> transfers.get(principal, id.value());
                case "DELETE" -> transfers.cancel(principal, id.value());
                default -> throw missing();
            };
        }
        var operation = switch (request.method()) {
            case "GET" -> services.operations().get(principal, id);
            case "DELETE" -> services.operations().cancel(principal, id);
            default -> throw missing();
        };
        return ok(AdminApiViews.operation(operation));
    }

    private AdminResponse events(AdminRequest request) {
        request.require("GET", 3);
        var id = new OperationId(UUID.fromString(request.path().get(1)));
        var principal = request.principal();
        var history = transfers.contains(id.value())
                ? transfers.history(principal, id.value())
                : services.operations().history(principal, id);
        return ok(AdminApiViews.history(history));
    }

    private AdminResponse list(AdminRequest request) {
        var query = request.query();
        var scope = scope(query);
        var type = query.containsKey("type") ? OperationType.valueOf(query.get("type")) : null;
        var status = query.containsKey("status") ? OperationStatus.valueOf(query.get("status")) : null;
        var page = request.page(50);
        return ok(catalog.page(request.principal(), scope, type, status, page.offset(), page.limit()));
    }

    private ControlResource scope(Map<String, String> query) {
        var cluster = services.inventory().clusterId();
        if (query.containsKey("nodeId") && query.containsKey("groupId")) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        if (query.containsKey("nodeId")) {
            return new ControlResource.Node(cluster, new NodeId(query.get("nodeId")));
        }
        if (query.containsKey("groupId")) {
            return new ControlResource.Group(cluster, new GroupId(query.get("groupId")));
        }
        return new ControlResource.Cluster(cluster);
    }
}
