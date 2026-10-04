package io.hyperraft.control.security;

import java.util.Objects;
import java.util.Set;

/**
 * Immutable authenticated identity presented to the Control application.
 *
 * <p>Credentials and HTTP objects remain with the authentication adapter.
 */
public record ControlPrincipal(String principalId, Set<RoleAssignment> roles) {
    public ControlPrincipal {
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(roles, "roles");
        if (principalId.isBlank() || principalId.length() > 128) {
            throw new IllegalArgumentException("invalid principal id");
        }
        roles = Set.copyOf(roles);
    }
}
