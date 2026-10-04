package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import java.time.Instant;
import java.util.Objects;

/**
 * Immutable security audit fact without a credential or request body.
 */
public record ControlAuditEvent(Instant at, String principalId,
                                Permission permission, ControlResource resource,
                                OperationId operationId, OperationStatus outcome) {
    public ControlAuditEvent {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(principalId, "principalId");
        Objects.requireNonNull(permission, "permission");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(outcome, "outcome");
    }
}
