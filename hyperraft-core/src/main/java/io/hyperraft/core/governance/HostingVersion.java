package io.hyperraft.core.governance;

import java.util.Objects;
import java.util.UUID;

/**
 * Identifies a durable Node catalog independently of its running incarnation.
 *
 * <p>Normal restart preserves both fields. Every hosting or attribution change
 * advances the revision; a new epoch denotes a different storage history.
 */
public record HostingVersion(UUID catalogEpoch, long catalogRevision) {
    public HostingVersion {
        Objects.requireNonNull(catalogEpoch, "catalogEpoch");
        if (catalogRevision < 0) {
            throw new IllegalArgumentException("negative catalog revision");
        }
    }

    /**
     * Advances without permitting revision wraparound or changing storage identity.
     */
    public HostingVersion next() {
        return new HostingVersion(catalogEpoch, Math.incrementExact(catalogRevision));
    }
}
