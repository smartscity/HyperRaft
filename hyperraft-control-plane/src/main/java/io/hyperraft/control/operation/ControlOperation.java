package io.hyperraft.control.operation;

import io.hyperraft.control.security.ControlResource;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.control.rebalance.RebalanceStatus;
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
    private final OperationTimeline timeline;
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
        timeline = new OperationTimeline(recoveredStatus == OperationStatus.INDETERMINATE);
        record(recoveredStatus == OperationStatus.PENDING
                ? OperationEvent.Kind.SUBMITTED : OperationEvent.Kind.RECOVERED);
    }

    public synchronized OperationView view() {
        return new OperationView(id, type, resource, principalId,
                submittedAt, updatedAt, status, result, failureCode,
                groupsTotal, groupsCompleted, groupsBlocked);
    }

    public synchronized boolean cancellationRequested() {
        return status == OperationStatus.CANCEL_REQUESTED;
    }

    /**
     * Returns the retained process-local history under the operation monitor.
     */
    public synchronized OperationHistory history() {
        return timeline.snapshot();
    }

    /**
     * Records a distinct phase observed from the owning Rebalance executor.
     *
     * <p>Intermediate phases may pass between observations; this history is a
     * diagnostic sample and never substitutes for the executor's state machine.
     */
    public synchronized void rebalancePhase(GroupId groupId,
                                            RebalanceStatus.Phase phase) {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(phase, "phase");
        if (!status.terminal() && !timeline.samePhase(groupId, phase)) {
            updatedAt = Instant.now();
            timeline.append(OperationEvent.Kind.REBALANCE_PHASE, view(), groupId, phase);
        }
    }

    public synchronized void progress(int total, int completed, int blocked) {
        if (status != OperationStatus.RUNNING && status != OperationStatus.CANCEL_REQUESTED) {
            throw new IllegalStateException("operation is not active");
        }
        if (total < groupsTotal || completed < groupsCompleted || blocked < 0
                || (long) completed + blocked > total) {
            throw new IllegalArgumentException("invalid operation progress");
        }
        if (groupsTotal == total && groupsCompleted == completed && groupsBlocked == blocked) {
            return;
        }
        groupsTotal = total;
        groupsCompleted = completed;
        groupsBlocked = blocked;
        updatedAt = Instant.now();
        record(OperationEvent.Kind.PROGRESS);
    }

    synchronized void start() {
        if (status != OperationStatus.PENDING) {
            throw new IllegalStateException("operation cannot start");
        }
        status = OperationStatus.RUNNING;
        updatedAt = Instant.now();
        record(OperationEvent.Kind.STATE_CHANGED);
    }

    synchronized void complete(String safeResult) {
        if (status != OperationStatus.RUNNING
                && status != OperationStatus.CANCEL_REQUESTED) {
            throw new IllegalStateException("operation cannot complete");
        }
        result = safeResult;
        status = OperationStatus.SUCCEEDED;
        updatedAt = Instant.now();
        record(OperationEvent.Kind.STATE_CHANGED);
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
        record(OperationEvent.Kind.STATE_CHANGED);
    }

    synchronized void cancel() {
        OperationStatus previous = status;
        if (status == OperationStatus.PENDING) {
            status = OperationStatus.CANCELLED;
        } else if (status == OperationStatus.RUNNING) {
            status = OperationStatus.CANCEL_REQUESTED;
        }
        if (status != previous) {
            updatedAt = Instant.now();
            record(OperationEvent.Kind.STATE_CHANGED);
        }
    }

    synchronized void cancelledAtSafeBoundary() {
        if (status == OperationStatus.CANCEL_REQUESTED) {
            status = OperationStatus.CANCELLED;
            updatedAt = Instant.now();
            record(OperationEvent.Kind.STATE_CHANGED);
        }
    }

    private void record(OperationEvent.Kind kind) {
        timeline.append(kind, view(), null, null);
    }
}
