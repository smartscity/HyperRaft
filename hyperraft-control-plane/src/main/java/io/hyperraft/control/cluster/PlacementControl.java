package io.hyperraft.control.cluster;

import io.hyperraft.control.placement.PlacementPlan;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import java.util.Objects;

/**
 * Authorizes side-effect-free desired Placement calculation from actual state.
 */
public final class PlacementControl {
    private final ControlInventory inventory;
    private final AuthorizationPolicy authorization;
    private final PlacementPlanner planner;

    public PlacementControl(ControlInventory inventory,
                            AuthorizationPolicy authorization) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.planner = new PlacementPlanner();
    }

    public PlacementPlan preview(ControlPrincipal principal) {
        authorization.require(principal, Permission.PLACEMENT_PLAN,
                new ControlResource.Cluster(inventory.clusterId()));
        return calculate();
    }

    PlacementPlan calculate() {
        return planner.plan(inventory.placementInput());
    }
}
