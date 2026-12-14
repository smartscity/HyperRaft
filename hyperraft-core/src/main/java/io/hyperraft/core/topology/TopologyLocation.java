package io.hyperraft.core.topology;

/**
 * Identifies the physical failure domains attested for one Node.
 *
 * <p>Zone names are scoped to a region. Host identities are inventory-wide,
 * independent of process IDs and network endpoints.
 */
public record TopologyLocation(String region, String zone, String host) {
    public TopologyLocation {
        requireLabel(region);
        requireLabel(zone);
        requireLabel(host);
    }

    static void requireLabel(String label) {
        if (label == null || label.isBlank() || !label.equals(label.strip())
                || label.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid topology label");
        }
    }
}
