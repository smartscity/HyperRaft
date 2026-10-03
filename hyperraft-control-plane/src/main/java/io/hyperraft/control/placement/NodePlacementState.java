package io.hyperraft.control.placement;

/**
 * A caller-supplied operational observation for one placement calculation.
 *
 * <p>This value does not own the Node lifecycle or alter a running Replica.
 */
public enum NodePlacementState {
    ACTIVE,
    DRAINING,
    UNAVAILABLE
}
