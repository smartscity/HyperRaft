package io.hyperraft.control.security;

import java.util.EnumSet;
import java.util.Set;

/**
 * Named collections of typed permissions; the policy checks permissions.
 */
public enum Role {
    VIEWER(EnumSet.of(Permission.CLUSTER_READ, Permission.NODE_READ,
            Permission.GROUP_READ, Permission.OPERATION_READ,
            Permission.DIAGNOSTICS_READ, Permission.PLACEMENT_PLAN)),
    OPERATOR(EnumSet.of(Permission.CLUSTER_READ, Permission.NODE_READ,
            Permission.NODE_DRAIN, Permission.GROUP_READ,
            Permission.MEMBERSHIP_CHANGE, Permission.LEADERSHIP_TRANSFER,
            Permission.SNAPSHOT_TRIGGER, Permission.PLACEMENT_PLAN,
            Permission.REBALANCE_EXECUTE, Permission.OPERATION_READ,
            Permission.OPERATION_CANCEL, Permission.DIAGNOSTICS_READ)),
    ADMIN(EnumSet.allOf(Permission.class));

    private final Set<Permission> permissions;

    Role(Set<Permission> permissions) {
        this.permissions = Set.copyOf(permissions);
    }

    public boolean grants(Permission permission) {
        return permissions.contains(permission);
    }
}
