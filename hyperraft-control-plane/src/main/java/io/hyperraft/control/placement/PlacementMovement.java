package io.hyperraft.control.placement;

/**
 * Difference in assignments between the supplied current view and target.
 *
 * <p>These counts are diagnostics, not migration commands.
 */
public record PlacementMovement(long addedNodes, long removedNodes, long roleChanges) {
    public PlacementMovement {
        if (addedNodes < 0 || removedNodes < 0 || roleChanges < 0) {
            throw new IllegalArgumentException("negative placement movement");
        }
    }
}
