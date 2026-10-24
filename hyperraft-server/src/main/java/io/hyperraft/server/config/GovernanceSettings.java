package io.hyperraft.server.config;

import java.util.Objects;
import java.util.UUID;

/**
 * Explicit local enrollment in one Control authority and hosting format v2.
 *
 * <p>Initialization permits first enrollment or migration; it never resets an
 * existing catalog, missing-used store, authority or incarnation history.
 */
public record GovernanceSettings(UUID authorityId, boolean initialize) {
    public GovernanceSettings {
        Objects.requireNonNull(authorityId, "authorityId");
    }
}
