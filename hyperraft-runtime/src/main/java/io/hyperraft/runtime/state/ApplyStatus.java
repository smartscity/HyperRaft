package io.hyperraft.runtime.state;

public enum ApplyStatus {
    RUNNING,
    INSTALLING,
    APPLY_FAILED,
    STOPPED
}
