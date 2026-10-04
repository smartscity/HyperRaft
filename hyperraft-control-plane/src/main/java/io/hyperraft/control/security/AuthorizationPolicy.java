package io.hyperraft.control.security;

import java.util.Objects;

/**
 * Central permission and resource-scope policy for every Control capability.
 *
 * <p>An absent, unknown, or unrelated grant always denies. A Cluster grant
 * covers only resources within that Cluster; Node and Group grants never
 * cover other resource kinds.
 */
public final class AuthorizationPolicy {
    public void require(ControlPrincipal principal, Permission permission,
                        ControlResource resource) {
        Objects.requireNonNull(permission, "permission");
        Objects.requireNonNull(resource, "resource");
        if (principal == null || principal.roles().stream().noneMatch(grant ->
                grant.role().grants(permission) && covers(grant.scope(), resource))) {
            throw new AuthorizationFailure();
        }
    }

    private static boolean covers(ControlResource scope, ControlResource resource) {
        if (!scope.clusterId().equals(resource.clusterId())) {
            return false;
        }
        return scope instanceof ControlResource.Cluster || scope.equals(resource);
    }
}
