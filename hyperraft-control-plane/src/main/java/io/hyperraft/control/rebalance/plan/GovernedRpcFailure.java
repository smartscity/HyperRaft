package io.hyperraft.control.rebalance.plan;

import io.hyperraft.transport.rpc.AdminReason;
import io.hyperraft.transport.rpc.AdminStatus;

/**
 * Retains typed owner rejection separately from transport-unknown outcome.
 */
public final class GovernedRpcFailure extends RuntimeException {
    private final AdminStatus status;
    private final AdminReason reason;

    public GovernedRpcFailure(AdminStatus status, AdminReason reason) {
        super(reason == null ? status.name() : reason.name());
        this.status = java.util.Objects.requireNonNull(status);
        this.reason = reason;
    }

    public AdminStatus status() {
        return status;
    }

    public AdminReason reason() {
        return reason;
    }
}
