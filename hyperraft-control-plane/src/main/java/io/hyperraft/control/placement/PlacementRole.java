package io.hyperraft.control.placement;

import io.hyperraft.core.identity.NodeId;

/**
 * Role-specific ranking behavior for a target assignment.
 */
enum PlacementRole {
    VOTER {
        @Override
        boolean retained(CurrentGroupPlacement current, NodeId nodeId) {
            return current.voters().contains(nodeId);
        }
    },
    LEARNER {
        @Override
        boolean retained(CurrentGroupPlacement current, NodeId nodeId) {
            return current.learners().contains(nodeId);
        }
    };

    abstract boolean retained(CurrentGroupPlacement current, NodeId nodeId);
}
