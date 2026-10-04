package io.hyperraft.control.operation;

/**
 * Supported management mutation families, independent of Raft protocol types.
 */
public enum OperationType {
    NODE_DRAIN,
    GROUP_CREATE,
    MEMBERSHIP_CHANGE,
    LEADERSHIP_TRANSFER,
    SNAPSHOT_CAPTURE,
    REBALANCE
}
