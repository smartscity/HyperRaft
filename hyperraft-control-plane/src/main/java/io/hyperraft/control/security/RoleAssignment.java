package io.hyperraft.control.security;

import java.util.Objects;

/**
 * One role granted over a bounded Cluster, Node, or Group scope.
 */
public record RoleAssignment(Role role, ControlResource scope) {
    public RoleAssignment {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(scope, "scope");
    }
}
