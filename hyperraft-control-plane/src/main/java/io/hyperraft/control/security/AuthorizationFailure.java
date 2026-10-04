package io.hyperraft.control.security;

/**
 * Default-deny authorization outcome without credential or internal details.
 */
public final class AuthorizationFailure extends RuntimeException {
    public AuthorizationFailure() {
        super("NOT_AUTHORIZED");
    }
}
