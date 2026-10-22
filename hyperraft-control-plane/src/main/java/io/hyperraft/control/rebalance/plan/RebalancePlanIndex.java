package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.Objects;
import java.util.UUID;

/**
 * Binds a published immutable blob and creation key to at most one execution identity.
 */
record RebalancePlanIndex(UUID planId, String digest, String creatorId, String createKeyHash,
                          String requestDigest, long createdAt, long expiresAt,
                          long blobBytes, UUID operationId) {
    RebalancePlanIndex {
        Objects.requireNonNull(planId);
        CanonicalGovernanceEncoding.requireDigest(digest);
        CanonicalGovernanceEncoding.requireDigest(createKeyHash);
        CanonicalGovernanceEncoding.requireDigest(requestDigest);
        CanonicalGovernanceEncoding.identity(creatorId);
        if (createdAt < 0 || expiresAt <= createdAt || blobBytes < 16
                || blobBytes > RebalancePlanCodec.MAX_PLAN) {
            throw new IllegalArgumentException("invalid plan index");
        }
    }

    RebalancePlanIndex bind(UUID operation) {
        if (operationId != null) {
            throw new IllegalStateException("plan has already been consumed");
        }
        return new RebalancePlanIndex(planId, digest, creatorId, createKeyHash,
                requestDigest, createdAt, expiresAt, blobBytes, Objects.requireNonNull(operation));
    }
}
