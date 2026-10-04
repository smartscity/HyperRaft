package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import java.time.Instant;
import java.util.Objects;

/**
 * Durable idempotency receipt without credentials or Raft actual state.
 */
public record StoredAdmission(OperationId id, OperationType type,
                              ControlResource resource, String principalId,
                              String key, String fingerprintHash,
                              Instant submittedAt) {
    public StoredAdmission {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fingerprintHash, "fingerprintHash");
        Objects.requireNonNull(submittedAt, "submittedAt");
        if (principalId.isBlank() || key.isBlank() || fingerprintHash.length() != 64) {
            throw new IllegalArgumentException("invalid admission receipt");
        }
    }
}
