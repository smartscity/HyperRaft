package io.hyperraft.control.placement;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

/**
 * An immutable inventory observation used to evaluate one Cluster plan.
 *
 * <p>The optional failure domain is a caller-provided topology label such as
 * a zone. A null label means that domain diversity is unknown for this Node.
 */
public record PlacementNode(ClusterId clusterId, NodeId nodeId, NodePlacementState state,
                            NodeLoad currentLoad, String failureDomain) {
    public PlacementNode {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(currentLoad, "currentLoad");
        if (failureDomain != null && failureDomain.isBlank()) {
            throw new IllegalArgumentException("blank failure domain");
        }
    }

    public boolean eligible() {
        return state == NodePlacementState.ACTIVE;
    }
}
