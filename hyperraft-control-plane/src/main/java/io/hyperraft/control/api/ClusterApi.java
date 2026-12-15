package io.hyperraft.control.api;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.Map;
import lombok.RequiredArgsConstructor;

import static io.hyperraft.control.api.AdminRequest.missing;
import static io.hyperraft.control.api.AdminResponse.accepted;
import static io.hyperraft.control.api.AdminResponse.ok;

/**
 * Serves cluster and Node resources. The inventory route uses sampled data,
 * while detail and placement routes retain their live observation semantics.
 */
@RequiredArgsConstructor
final class ClusterApi {
    private final ControlApiServices services;
    private final InventoryApi inventoryReads;
    private final RebalanceApi rebalance;

    AdminResponse health(AdminRequest request) {
        requireClusterRead(request);
        return ok(Map.of("status", "SERVING", "clusterId", services.inventory().clusterId().value()));
    }

    AdminResponse summary(AdminRequest request) {
        requireClusterRead(request);
        var inventory = services.inventory();
        return ok(Map.of("clusterId", inventory.clusterId().value(),
                "nodeCount", inventory.nodes().size(),
                "groupCount", inventory.groups().size(),
                "operations", services.operations().count(request.principal(), cluster(), null, null),
                "health", "UNKNOWN"));
    }

    private void requireClusterRead(AdminRequest request) {
        request.require("GET", 1);
        services.authorization().require(request.principal(), Permission.CLUSTER_READ, cluster());
    }

    private ControlResource.Cluster cluster() {
        return new ControlResource.Cluster(services.inventory().clusterId());
    }

    AdminResponse inventory(AdminRequest request) {
        if (inventoryReads == null) {
            throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
        }
        return ok(inventoryReads.read(request.method(), request.path(), request.query(), request.principal()));
    }

    /**
     * Requires Node scope before observing hosted Groups or rejecting a legacy drain.
     */
    AdminResponse nodes(AdminRequest request) {
        var path = request.path();
        var principal = request.principal();
        var inventory = services.inventory();
        if (path.size() == 1) {
            request.require("GET", 1);
            services.authorization().require(principal, Permission.NODE_READ, cluster());
            return request.page(50).ids(inventory.nodes().stream().map(NodeId::value).sorted().toList());
        }
        if (path.size() > 3) {
            throw missing();
        }
        NodeId id = new NodeId(path.get(1));
        if (!inventory.nodes().contains(id)) {
            throw missing();
        }
        var resource = new ControlResource.Node(inventory.clusterId(), id);
        if (path.size() == 2) {
            request.require("GET", 2);
            services.authorization().require(principal, Permission.NODE_READ, resource);
            return nodeDetail(id);
        }
        request.require("POST", 3);
        if (!path.get(2).equals("drain")) {
            throw missing();
        }
        rebalance.requireLegacyAllowed(principal, Permission.NODE_DRAIN, resource);
        return accepted(services.drains().drain(principal, id, request.idempotencyKey()));
    }

    private AdminResponse nodeDetail(NodeId id) {
        var inventory = services.inventory();
        var node = inventory.registry().nodes().get(id);
        var hosted = inventory.groups().stream()
                .map(inventory::observe)
                .filter(group -> group.hostedNodes().contains(id))
                .toList();
        return ok(Map.of("nodeId", id.value(), "endpoint",
                node.endpoint().host() + ":" + node.endpoint().port(),
                "operationalState", inventory.intents().state(id).name(),
                "health", "UNKNOWN", "hostedGroups", hosted.stream()
                        .map(group -> group.groupId().value()).toList(),
                "voterCount", hosted.stream().filter(group ->
                        group.membership().configuration().voters().contains(id)).count(),
                "learnerCount", hosted.stream().filter(group ->
                        group.membership().configuration().learners().contains(id)).count(),
                "leaderCount", hosted.stream().filter(group ->
                        id.equals(group.leader())).count()));
    }

    /**
     * Filters the complete planner result only after computing the target.
     */
    AdminResponse placement(AdminRequest request) {
        request.require("GET", 2);
        if (!request.path().get(1).equals("preview")) {
            throw missing();
        }
        var page = request.page(20);
        String filter = request.query().get("groupId");
        GroupId group = filter == null ? null : new GroupId(filter);
        if (group != null && !services.inventory().contains(group)) {
            throw missing();
        }
        return ok(AdminApiViews.placement(services.placement().preview(request.principal()),
                page.offset(), page.limit(), group));
    }
}
