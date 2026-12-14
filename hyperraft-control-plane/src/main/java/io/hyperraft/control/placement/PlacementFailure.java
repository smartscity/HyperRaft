package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;

/**
 * Typed failure of the whole atomic desired-placement calculation.
 */
public final class PlacementFailure extends IllegalStateException {
    public enum Reason {
        INSUFFICIENT_ELIGIBLE_NODES,
        UNSATISFIABLE_PLACEMENT,
        INSUFFICIENT_VOTER_ZONES,
        INVALID_INVENTORY
    }

    private final Reason reason;
    private final GroupId groupId;
    private final int eligibleNodes;

    public PlacementFailure(Reason reason, GroupId groupId, int eligibleNodes) {
        super(reason + (groupId == null ? "" : " for " + groupId.value())
                + " (eligibleNodes=" + eligibleNodes + ")");
        this.reason = reason;
        this.groupId = groupId;
        this.eligibleNodes = eligibleNodes;
    }

    public Reason reason() {
        return reason;
    }

    public GroupId groupId() {
        return groupId;
    }

    public int eligibleNodes() {
        return eligibleNodes;
    }
}
