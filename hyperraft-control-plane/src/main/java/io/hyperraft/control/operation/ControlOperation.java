package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import java.time.Instant;
import java.util.Objects;

/**
 * Owns the lifecycle and progress invariants of one admitted mutation.
 *
 * <p>All transitions are synchronized. Cancellation is cooperative: a caller
 * may stop future steps, but never rolls back an already issued Raft command.
 */
public final class ControlOperation {
    private final OperationId id;
    private final OperationType type;
    private final ControlResource resource;
    private final String principalId;
    private final Instant submittedAt;
    private Instant updatedAt;
    private OperationStatus status = OperationStatus.PENDING;
    private String result;
    private ControlFailure.Code failureCode;
    private int groupsTotal;
    private int groupsCompleted;
    private int groupsBlocked;

    ControlOperation(OperationId id, OperationType type, ControlResource resource,
                     String principalId) {
        this(id, type, resource, principalId, Instant.now(), OperationStatus.PENDING);
    }

    ControlOperation(OperationId id, OperationType type, ControlResource resource,
                     String principalId, Instant submittedAt,
                     OperationStatus recoveredStatus) {
        this.id = Objects.requireNonNull(id, "id");
        this.type = Objects.requireNonNull(type, "type");
        this.resource = Objects.requireNonNull(resource, "resource");
        this.principalId = Objects.requireNonNull(principalId, "principalId");
        this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
        this.updatedAt = Instant.now();
        this.status = Objects.requireNonNull(recoveredStatus, "recoveredStatus");
        if (recoveredStatus != OperationStatus.PENDING
                && recoveredStatus != OperationStatus.INDETERMINATE) {
            throw new IllegalArgumentException("invalid recovered status");
        }
    }

    public synchronized OperationView view() {
        return new OperationView(id, type, resource, principalId,
                submittedAt, updatedAt, status, result, failureCode,
                groupsTotal, groupsCompleted, groupsBlocked);
    }

    public synchronized boolean cancellationRequested() {
        return status == OperationStatus.CANCEL_REQUESTED;
    }

    public synchronized void progress(int total, int completed, int blocked) {
        if (status != OperationStatus.RUNNING && status != OperationStatus.CANCEL_REQUESTED) {
            throw new IllegalStateException("operation is not active");
        }
        if (total < groupsTotal || completed < groupsCompleted || blocked < 0
                || (long) completed + blocked > total) {
            throw new IllegalArgumentException("invalid operation progress");
        }
        groupsTotal = total;
        groupsCompleted = completed;
        groupsBlocked = blocked;
        updatedAt = Instant.now();
    }

    synchronized void start() {
        if (status != OperationStatus.PENDING) {
            throw new IllegalStateException("operation cannot start");
        }
        status = OperationStatus.RUNNING;
        updatedAt = Instant.now();
    }

    synchronized void complete(String safeResult) {
        if (status != OperationStatus.RUNNING
                && status != OperationStatus.CANCEL_REQUESTED) {
            throw new IllegalStateException("operation cannot complete");
        }
        result = safeResult;
        status = OperationStatus.SUCCEEDED;
        updatedAt = Instant.now();
    }

    synchronized void fail(ControlFailure.Code code) {
        if (status.terminal()) {
            return;
        }
        failureCode = Objects.requireNonNull(code, "code");
        status = code == ControlFailure.Code.INDETERMINATE
                || code == ControlFailure.Code.TIMEOUT
                ? OperationStatus.INDETERMINATE : OperationStatus.FAILED;
        updatedAt = Instant.now();
    }

    synchronized void cancel() {
        if (status == OperationStatus.PENDING) {
            status = OperationStatus.CANCELLED;
        } else if (status == OperationStatus.RUNNING) {
            status = OperationStatus.CANCEL_REQUESTED;
        }
        updatedAt = Instant.now();
    }

    synchronized void cancelledAtSafeBoundary() {
        if (status == OperationStatus.CANCEL_REQUESTED) {
            status = OperationStatus.CANCELLED;
            updatedAt = Instant.now();
        }
    }
}
