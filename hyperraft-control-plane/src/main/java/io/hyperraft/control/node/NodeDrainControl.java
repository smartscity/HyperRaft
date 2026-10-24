package io.hyperraft.control.node;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.cluster.RebalanceControl;
import io.hyperraft.control.group.GroupAdministration;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.ControlOperation;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Orchestrates a safe Node drain through existing Placement and Rebalance.
 *
 * <p>Durable desired DRAINING intent is published before any migration.
 * Each affected Group obtains only its own short-lived Control conflict lease;
 * the Rebalance Executor then owns all Replica and Membership steps. Cancellation
 * stops admission of the next Group and never rolls back a committed change.
 */
public final class NodeDrainControl {
    private final ControlInventory inventory;
    private final GroupAdministration administration;
    private final RebalanceControl rebalance;
    private final OperationCoordinator operations;
    private final AuthorizationPolicy authorization;
    private final PlacementPlanner planner = new PlacementPlanner();

    public NodeDrainControl(ControlInventory inventory,
                            GroupAdministration administration,
                            RebalanceControl rebalance,
                            OperationCoordinator operations,
                            AuthorizationPolicy authorization) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.administration = Objects.requireNonNull(administration, "administration");
        this.rebalance = Objects.requireNonNull(rebalance, "rebalance");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
    }

    public OperationView drain(ControlPrincipal principal, NodeId nodeId,
                               String idempotencyKey) {
        Objects.requireNonNull(nodeId, "nodeId");
        ControlResource.Node resource =
                new ControlResource.Node(inventory.clusterId(), nodeId);
        authorization.require(principal, Permission.NODE_DRAIN, resource);
        if (!inventory.completeGroupInventory()) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        if (!inventory.nodes().contains(nodeId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return operations.submit(principal, Permission.NODE_DRAIN,
                OperationType.NODE_DRAIN, resource, Set.of(resource),
                idempotencyKey, nodeId.value(), operation -> run(nodeId, operation));
    }

    /**
     * Reconciles durable drain intents after a Control process restart.
     *
     * <p>The caller supplies an explicitly authorized service principal after
     * all Client and Rebalance adapters are ready. Each new attempt receives a
     * distinct admission key; an earlier receipt remains indeterminate under
     * its original OperationId and can never be mistaken for this attempt.
     */
    public List<OperationView> resumePending(ControlPrincipal servicePrincipal) {
        Objects.requireNonNull(servicePrincipal, "servicePrincipal");
        return inventory.intents().drainingNodes().stream()
                .sorted(java.util.Comparator.comparing(NodeId::value))
                .map(node -> drain(servicePrincipal, node,
                        "resume-" + java.util.UUID.randomUUID()))
                .toList();
    }

    private void run(NodeId drained, ControlOperation operation) {
        var planned = planner.plan(inventory.placementInputExcluding(drained));
        if (operation.cancellationRequested()) {
            return;
        }
        inventory.intents().markDraining(drained);
        List<GroupPlacementTarget> targets = planned.targets().values().stream().toList();
        int completed = 0;
        operation.progress(targets.size(), completed, 0);
        for (GroupPlacementTarget target : targets) {
            if (operation.cancellationRequested()) {
                inventory.intents().clearDraining(drained);
                return;
            }
            GroupId groupId = target.groupId();
            var actual = administration.observe(groupId);
            if (!actual.hostedNodes().contains(drained)
                    && !actual.membership().configuration().participants().contains(drained)) {
                completed++;
                operation.progress(targets.size(), completed, 0);
                continue;
            }
            ControlResource.Group group =
                    new ControlResource.Group(inventory.clusterId(), groupId);
            try (OperationCoordinator.OperationLease ignored =
                         operations.reserve(operation, group)) {
                rebalance.converge(target, operation);
            } catch (ControlFailure failure) {
                operation.progress(targets.size(), completed, 1);
                throw failure;
            }
            completed++;
            operation.progress(targets.size(), completed, 0);
        }
        for (GroupId groupId : inventory.groups()) {
            var actual = administration.observe(groupId);
            if (actual.hostedNodes().contains(drained)
                    || actual.membership().configuration().participants().contains(drained)) {
                throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
            }
        }
    }
}
