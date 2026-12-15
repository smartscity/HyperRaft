package io.hyperraft.control.api;

import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.leadership.TransferReason;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Set;
import lombok.RequiredArgsConstructor;

import static io.hyperraft.control.api.AdminRequest.missing;
import static io.hyperraft.control.api.AdminRequestBody.required;
import static io.hyperraft.control.api.AdminResponse.accepted;
import static io.hyperraft.control.api.AdminResponse.ok;

/**
 * Adapts Group reads and actions to the configured Control capabilities.
 * Sampled state checks its own resource scope before accessing the cache.
 */
@RequiredArgsConstructor
final class GroupApi {
    private final ControlApiServices services;
    private final ReplicaStateApi replicaState;
    private final LeadershipApi transfers;
    private final RebalanceApi rebalance;

    AdminResponse capabilities(AdminRequest request) {
        request.require("GET", 1);
        if (!Set.of("groupId").containsAll(request.query().keySet())) {
            throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
        }
        String group = request.query().get("groupId");
        return ok(state().capabilities(request.principal(), group == null ? null : new GroupId(group)));
    }

    private ReplicaStateApi state() {
        if (replicaState == null) {
            throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
        }
        return replicaState;
    }

    AdminResponse diagnostics(AdminRequest request) {
        request.require("GET", 3);
        if (!request.path().get(1).equals("groups")) {
            throw missing();
        }
        GroupId id = knownGroup(request.path().get(2));
        services.authorization().require(request.principal(), Permission.DIAGNOSTICS_READ, resource(id));
        return ok(AdminApiViews.group(services.groups().inspect(request.principal(), id)));
    }

    /**
     * Resolves the resource before dispatching a subroute. Only commands that
     * accept JSON consume the body, after any required upgrade checks.
     */
    AdminResponse groups(AdminRequest request) throws IOException {
        var path = request.path();
        var principal = request.principal();
        if (path.size() == 1) {
            request.require("GET", 1);
            var inventory = services.inventory();
            services.authorization().require(principal, Permission.GROUP_READ,
                    new ControlResource.Cluster(inventory.clusterId()));
            return request.page(50).ids(inventory.groups().stream().map(GroupId::value).toList());
        }
        if (path.size() > 3) {
            throw missing();
        }
        if (path.size() == 3 && path.get(2).equals("state") && request.method().equals("GET")) {
            return ok(state().read(new GroupId(path.get(1)), request.query(), principal));
        }
        GroupId id = knownGroup(path.get(1));
        if (path.size() == 2) {
            request.require("GET", 2);
            return detail(principal, id);
        }
        if (request.method().equals("GET")) {
            return switch (path.get(2)) {
                case "snapshots" -> ok(AdminApiViews.snapshot(services.snapshots().inspect(principal, id)));
                case "rebalance" -> ok(AdminApiViews.rebalance(services.rebalance().inspect(principal, id)));
                default -> throw missing();
            };
        }
        request.require("POST", 3);
        return switch (path.get(2)) {
            case "snapshots" -> accepted(services.snapshots().trigger(principal, id, request.idempotencyKey()));
            case "membership" -> membership(request, id);
            case "leadership" -> {
                services.authorization().require(principal, Permission.LEADERSHIP_TRANSFER, resource(id));
                throw new TransferControlFailure(TransferReason.TRANSFER_API_UPGRADE_REQUIRED);
            }
            case "leadership-transfers" -> transfers.prepare(request, id);
            case "rebalance" -> executeLegacy(request, id);
            default -> throw missing();
        };
    }

    private GroupId knownGroup(String value) {
        GroupId group = new GroupId(value);
        if (!services.inventory().contains(group)) {
            throw missing();
        }
        return group;
    }

    private ControlResource.Group resource(GroupId group) {
        return new ControlResource.Group(services.inventory().clusterId(), group);
    }

    private AdminResponse detail(ControlPrincipal principal, GroupId group) {
        var result = new LinkedHashMap<>(AdminApiViews.group(services.groups().inspect(principal, group)));
        try {
            result.put("snapshot", AdminApiViews.snapshot(services.snapshots().inspect(principal, group)));
        } catch (ControlFailure failure) {
            result.put("snapshot", null);
            result.put("snapshotAvailability", failure.code().name());
        }
        return ok(result);
    }

    private AdminResponse membership(AdminRequest request, GroupId group) throws IOException {
        rebalance.requireLegacyAllowed(request.principal(), Permission.MEMBERSHIP_CHANGE, resource(group));
        var body = request.body();
        var action = AdminCommand.ChangeMembership.Action.valueOf(required(body, "action"));
        NodeId target = new NodeId(required(body, "target"));
        NodeId source = body.hasNonNull("source") ? new NodeId(required(body, "source")) : null;
        boolean retain = body.path("retainSourceAsLearner").asBoolean(false);
        var change = new AdminCommand.ChangeMembership(action, target, source, retain);
        return accepted(services.groups().changeMembership(request.principal(), group,
                change, request.idempotencyKey()));
    }

    private AdminResponse executeLegacy(AdminRequest request, GroupId group) {
        rebalance.requireLegacyAllowed(request.principal(), Permission.REBALANCE_EXECUTE, resource(group));
        var target = services.placement().preview(request.principal()).targets().get(group);
        if (target == null) {
            throw missing();
        }
        return accepted(services.rebalance().execute(request.principal(), target, request.idempotencyKey()));
    }
}
