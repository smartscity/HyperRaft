package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.Objects;
import java.util.UUID;

/**
 * Records an explicit request to stop advancement without claiming remote rollback.
 */
public record RebalanceCancellation(UUID cancellationId, UUID attemptId, String principalId,
                                    String keyHash, long expectedRevision, long requestedAt) {
    public RebalanceCancellation {
        Objects.requireNonNull(cancellationId);
        Objects.requireNonNull(attemptId);
        CanonicalGovernanceEncoding.identity(principalId);
        CanonicalGovernanceEncoding.requireDigest(keyHash);
        if (expectedRevision < 1 || requestedAt < 0) {
            throw new IllegalArgumentException("invalid cancellation identity");
        }
    }
}
