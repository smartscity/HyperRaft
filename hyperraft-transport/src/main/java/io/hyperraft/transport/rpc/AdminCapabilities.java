package io.hyperraft.transport.rpc;

import java.util.Map;
import java.util.Objects;

/**
 * Declares implemented features on one responding Node.
 *
 * <p>A feature is supported only after its implementation is present; a newer
 * envelope version alone is not evidence of a supported mutation contract.
 */
public record AdminCapabilities(int schemaVersion, String nodeId,
                                Map<String, Support> features) implements AdminPayload {
    public enum Support {
        SUPPORTED, UNSUPPORTED, UNKNOWN
    }

    public AdminCapabilities {
        if (schemaVersion != 1 || nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("invalid capabilities identity");
        }
        features = Map.copyOf(Objects.requireNonNull(features, "features"));
        if (features.size() > 32) {
            throw new IllegalArgumentException("too many capabilities");
        }
    }
}
