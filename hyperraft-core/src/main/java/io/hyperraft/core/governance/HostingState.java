package io.hyperraft.core.governance;

/**
 * Local durable hosting authorization, separate from Raft Membership and readiness.
 */
public enum HostingState {
    ABSENT,
    HOSTED,
    TOMBSTONED,
    CLEANED
}
