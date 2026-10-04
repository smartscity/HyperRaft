package io.hyperraft.control.operation;

/**
 * Control workflow status; it never replaces an observation of Raft state.
 */
public enum OperationStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    INDETERMINATE,
    CANCEL_REQUESTED,
    CANCELLED;

    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == INDETERMINATE
                || this == CANCELLED;
    }
}
