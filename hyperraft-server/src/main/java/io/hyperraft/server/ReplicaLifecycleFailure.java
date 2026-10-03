package io.hyperraft.server;

import java.util.Objects;

/**
 * Typed local Replica lifecycle rejection that can be reconciled later.
 */
public final class ReplicaLifecycleFailure extends IllegalStateException {
    public enum Reason { SNAPSHOT_INSTALLING, CLIENT_WORK_PENDING }

    private final Reason reason;

    public ReplicaLifecycleFailure(Reason reason) {
        super(Objects.requireNonNull(reason, "reason").name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
