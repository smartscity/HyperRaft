package io.hyperraft.control.rebalance.plan;

import java.util.Objects;

/**
 * Carries a bounded, typed plan admission or recovery failure across Control adapters.
 */
public final class RebalancePlanFailure extends RuntimeException {
    public enum Reason {
        NOT_FOUND, PLAN_EXPIRED, PLAN_BLOCKED, PLAN_MISMATCH, PLAN_STORE_FULL,
        REVISION_CONFLICT, KEY_CONFLICT, REPLAN_REQUIRED, GROUP_BUSY,
        CAPABILITY_NOT_AVAILABLE, EVIDENCE_UNAVAILABLE, NEEDS_RECONCILIATION,
        BUDGET_EXHAUSTED, CONTROL_STOPPED, CANCELLED, UPGRADE_REQUIRED, VIEW_CHANGED
    }

    private final Reason reason;
    private final Long revision;
    private final RebalanceConflict conflict;

    public RebalancePlanFailure(Reason reason) {
        this(reason, null, null);
    }

    public RebalancePlanFailure(Reason reason, Long revision) {
        this(reason, revision, null);
    }

    private RebalancePlanFailure(Reason reason, Long revision, RebalanceConflict conflict) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
        this.revision = revision;
        this.conflict = conflict;
    }

    public static RebalancePlanFailure changed(RebalanceConflict conflict) {
        return new RebalancePlanFailure(Reason.REPLAN_REQUIRED, null, Objects.requireNonNull(conflict));
    }

    public RebalanceConflict conflict() {
        return conflict;
    }

    public Long revision() {
        return revision;
    }

    public Reason reason() {
        return reason;
    }
}
