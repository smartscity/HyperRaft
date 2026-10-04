package io.hyperraft.control.node;

import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.core.identity.NodeId;
import java.util.Set;

/**
 * Owns desired Node drain exclusion independently of observed Replica state.
 *
 * <p>A production implementation must durably publish DRAINING before any
 * migration begins. This port does not claim a Node has actually drained.
 */
public interface NodeIntentStore extends AutoCloseable {
    NodePlacementState state(NodeId nodeId);

    void markDraining(NodeId nodeId);

    /**
     * Stops an unfinished desired drain without undoing actual Raft changes.
     */
    void clearDraining(NodeId nodeId);

    Set<NodeId> drainingNodes();

    @Override
    default void close() {}
}
