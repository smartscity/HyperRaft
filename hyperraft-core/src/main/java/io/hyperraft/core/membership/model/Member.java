package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.util.Objects;

public record Member(NodeId nodeId, MembershipRole role) {
    public Member {
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(role, "role");
    }
}
