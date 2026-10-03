package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import java.util.Objects;

/**
 * One Group's current placement view and hard candidate restrictions.
 */
public record GroupPlacementRequest(GroupId groupId, CurrentGroupPlacement current,
                                    PlacementConstraints constraints) {
    public GroupPlacementRequest {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(constraints, "constraints");
        if (!groupId.equals(current.groupId())) {
            throw new IllegalArgumentException("current placement belongs to another Group");
        }
    }

    public static GroupPlacementRequest newGroup(GroupId groupId) {
        return new GroupPlacementRequest(groupId, CurrentGroupPlacement.empty(groupId),
                PlacementConstraints.NONE);
    }
}
