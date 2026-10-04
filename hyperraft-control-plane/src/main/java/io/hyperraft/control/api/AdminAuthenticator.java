package io.hyperraft.control.api;

import io.hyperraft.control.security.ControlPrincipal;

/**
 * Converts one external bearer credential into a Control principal.
 *
 * <p>Deployments supply the credential source. Invalid, absent, or expired
 * credentials return {@code null}; authorization occurs separately.
 */
@FunctionalInterface
public interface AdminAuthenticator {
    ControlPrincipal authenticate(String bearerCredential);
}
