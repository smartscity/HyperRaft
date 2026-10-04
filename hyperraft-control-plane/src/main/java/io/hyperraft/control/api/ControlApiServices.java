package io.hyperraft.control.api;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.cluster.PlacementControl;
import io.hyperraft.control.cluster.RebalanceControl;
import io.hyperraft.control.group.GroupControl;
import io.hyperraft.control.group.SnapshotControl;
import io.hyperraft.control.node.NodeDrainControl;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.security.AuthorizationPolicy;
import java.util.Objects;

/**
 * Immutable assembly of independently owned Control capabilities at the API boundary.
 */
public record ControlApiServices(ControlInventory inventory,
                                 GroupControl groups,
                                 SnapshotControl snapshots,
                                 PlacementControl placement,
                                 RebalanceControl rebalance,
                                 NodeDrainControl drains,
                                 OperationCoordinator operations,
                                 AuthorizationPolicy authorization) {
    public ControlApiServices {
        Objects.requireNonNull(inventory, "inventory");
        Objects.requireNonNull(groups, "groups");
        Objects.requireNonNull(snapshots, "snapshots");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(rebalance, "rebalance");
        Objects.requireNonNull(drains, "drains");
        Objects.requireNonNull(operations, "operations");
        Objects.requireNonNull(authorization, "authorization");
    }
}
