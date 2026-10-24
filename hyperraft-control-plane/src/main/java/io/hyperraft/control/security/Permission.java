package io.hyperraft.control.security;

/**
 * Typed authorization actions exposed by the versioned Admin API.
 */
public enum Permission {
    CLUSTER_READ,
    NODE_READ,
    NODE_DRAIN,
    GROUP_READ,
    GROUP_CREATE,
    MEMBERSHIP_CHANGE,
    LEADERSHIP_TRANSFER,
    LEADERSHIP_RECOVERY,
    SNAPSHOT_TRIGGER,
    PLACEMENT_PLAN,
    REBALANCE_EXECUTE,
    OPERATION_READ,
    OPERATION_CANCEL,
    DIAGNOSTICS_READ
}
