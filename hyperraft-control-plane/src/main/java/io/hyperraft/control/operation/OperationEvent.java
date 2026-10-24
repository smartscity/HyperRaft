package io.hyperraft.control.operation;

import io.hyperraft.control.rebalance.RebalanceStatus;
import io.hyperraft.core.identity.GroupId;
import java.time.Instant;
import java.util.Objects;

/**
 * One immutable diagnostic event emitted by an owning Control operation.
 *
 * <p>Sequence numbers are local to an operation. An event never establishes
 * Raft success or carries arbitrary exception text or application payloads.
 */
public record OperationEvent(long sequence, Instant at, Kind kind,
                             OperationStatus status, GroupId groupId,
                             RebalanceStatus.Phase phase,
                             ControlFailure.Code failureCode,
                             int groupsTotal, int groupsCompleted, int groupsBlocked) {
    public enum Kind {
        SUBMITTED,
        RECOVERED,
        STATE_CHANGED,
        PROGRESS,
        REBALANCE_PHASE
    }

    public OperationEvent {
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        if (sequence < 1 || groupsTotal < 0 || groupsCompleted < 0 || groupsBlocked < 0
                || (long) groupsCompleted + groupsBlocked > groupsTotal) {
            throw new IllegalArgumentException("invalid operation event");
        }
    }
}
