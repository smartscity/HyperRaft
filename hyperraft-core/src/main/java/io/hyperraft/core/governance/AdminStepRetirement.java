package io.hyperraft.core.governance;

import java.util.Objects;
import java.util.UUID;

/**
 * A single explicit retirement attempt and its correlated closure observation.
 */
public record AdminStepRetirement(UUID recoveryAttemptId, AdminStepObservation observation) {
    public AdminStepRetirement {
        Objects.requireNonNull(recoveryAttemptId, "recoveryAttemptId");
        Objects.requireNonNull(observation, "observation");
        if (!observation.futureAdmissionClosed()) {
            throw new IllegalArgumentException("retirement did not close future admission");
        }
    }
}
