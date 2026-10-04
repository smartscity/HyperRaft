package io.hyperraft.control.api;

import io.hyperraft.control.security.ControlPrincipal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Minimal deployment-supplied API key authentication adapter.
 *
 * <p>Keys are supplied by the deployer, never embedded in the application.
 * The adapter retains only SHA-256 digests and compares them in constant time.
 * Rotation is performed by replacing this immutable adapter.
 */
public final class ApiKeyAuthenticator implements AdminAuthenticator {
    private final Map<String, ControlPrincipal> principals;

    public ApiKeyAuthenticator(Map<String, ControlPrincipal> credentials) {
        Objects.requireNonNull(credentials, "credentials");
        if (credentials.isEmpty() || credentials.size() > 256) {
            throw new IllegalArgumentException("API key inventory bound");
        }
        Map<String, ControlPrincipal> hashed = new LinkedHashMap<>();
        credentials.forEach((secret, principal) -> {
            if (secret == null || secret.length() < 32 || secret.length() > 512
                    || principal == null) {
                throw new IllegalArgumentException("invalid API key credential");
            }
            if (hashed.put(java.util.HexFormat.of().formatHex(digest(secret)),
                    principal) != null) {
                throw new IllegalArgumentException("duplicate API key");
            }
        });
        principals = Map.copyOf(hashed);
    }

    @Override
    public ControlPrincipal authenticate(String bearerCredential) {
        if (bearerCredential == null || bearerCredential.length() < 32
                || bearerCredential.length() > 512) {
            return null;
        }
        byte[] candidate = digest(bearerCredential);
        ControlPrincipal match = null;
        for (var entry : principals.entrySet()) {
            byte[] known = java.util.HexFormat.of().parseHex(entry.getKey());
            if (MessageDigest.isEqual(known, candidate)) {
                match = entry.getValue();
            }
        }
        return match;
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new AssertionError("SHA-256 unavailable", failure);
        }
    }
}
