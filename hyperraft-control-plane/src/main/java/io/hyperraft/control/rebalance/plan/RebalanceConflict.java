package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.List;
import java.util.Objects;

/**
 * Describes the first sampled hard-dependency conflict without granting recovery authority.
 *
 * <p>Values are bounded diagnostic strings. Dependencies outside the requested
 * Group scope are represented by fingerprints, not another Group's identity or
 * membership. This value never replaces owner-side version validation.
 */
public record RebalanceConflict(Kind kind, String resource, String field, String expected, String actual) {
    public enum Kind { GROUP, NODE, POLICY, INVENTORY }

    public RebalanceConflict {
        Objects.requireNonNull(kind);
        CanonicalGovernanceEncoding.identity(resource);
        CanonicalGovernanceEncoding.identity(field);
        Objects.requireNonNull(expected);
        Objects.requireNonNull(actual);
        if (expected.length() > 2048 || actual.length() > 2048) {
            throw new IllegalArgumentException("conflict value exceeds diagnostic bound");
        }
    }

    public RebalanceConflict forScope(List<String> scope) {
        if (kind != Kind.GROUP || scope.contains(resource)) {
            return this;
        }
        return new RebalanceConflict(Kind.INVENTORY, "unselected-dependency", "dependencyFingerprint",
                fingerprint(List.of(resource, field, expected)), fingerprint(List.of(resource, field, actual)));
    }

    static String fingerprint(Object value) {
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-conflict-v1", value);
    }
}
