package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable externally inspectable progress of one Control operation.
 */
public record OperationView(OperationId id, OperationType type,
                            ControlResource resource, String principalId,
                            Instant submittedAt, Instant updatedAt,
                            OperationStatus status, String result,
                            ControlFailure.Code failureCode,
                            int groupsTotal, int groupsCompleted, int groupsBlocked) {
    public OperationView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(submittedAt, "submittedAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        Objects.requireNonNull(status, "status");
        if (groupsTotal < 0 || groupsCompleted < 0 || groupsBlocked < 0
                || (long) groupsCompleted + groupsBlocked > groupsTotal) {
            throw new IllegalArgumentException("invalid operation progress");
        }
    }
}
