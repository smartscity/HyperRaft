package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import java.util.Objects;
import java.util.UUID;

/**
 * Persists one bounded execution or explicit recovery attempt without renewing old sends.
 */
public record RebalanceAttempt(UUID attemptId, long number, Mode mode, String keyHash,
                               String principalId, long expectedRevision, long startedAt,
                               long stopsAt, long elapsedMillis, boolean finished) {
    public enum Mode { EXECUTE, CHECK, RETIRE, RESUME, CLOSE }

    public RebalanceAttempt {
        Objects.requireNonNull(attemptId);
        Objects.requireNonNull(mode);
        CanonicalGovernanceEncoding.requireDigest(keyHash);
        CanonicalGovernanceEncoding.identity(principalId);
        if (number < 1 || expectedRevision < 0 || startedAt < 0 || stopsAt <= startedAt
                || stopsAt - startedAt > 86_400_000 || elapsedMillis < 0) {
            throw new IllegalArgumentException("invalid execution attempt");
        }
    }

    public RebalanceAttempt finish(long elapsed) {
        return new RebalanceAttempt(attemptId, number, mode, keyHash, principalId,
                expectedRevision, startedAt, stopsAt, Math.max(elapsedMillis, elapsed), true);
    }
}
