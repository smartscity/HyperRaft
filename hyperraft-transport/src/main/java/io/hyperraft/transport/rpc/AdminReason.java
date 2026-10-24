package io.hyperraft.transport.rpc;

/**
 * Names governed rejection evidence independently of the transport status code.
 */
public enum AdminReason {
    TRANSFER_API_UPGRADE_REQUIRED,
    PRECONDITION_CHANGED,
    TICKET_EXPIRED,
    TICKET_RETIRED,
    INSTANCE_CHANGED,
    TRIGGER_CONSUMED,
    OPERATION_CONFLICT,
    NO_QUORUM_EVIDENCE,
    INVALID_TICKET,
    UNKNOWN_OUTCOME,
    AUTHORITY_MISMATCH,
    STEP_BUSY,
    STEP_RETIRED,
    ACCEPTED_PENDING,
    EVIDENCE_UNAVAILABLE,
    STORAGE_UNAVAILABLE,
    CAPABILITY_NOT_AVAILABLE,
    BACKPRESSURE,
    DEADLINE_EXCEEDED,
    CONTROL_STOPPED,
    UPGRADE_REQUIRED;

    /**
     * Preserves v6 rejection frames for every existing S1 reason.
     */
    public byte wireVersion() {
        return switch (this) {
            case TRANSFER_API_UPGRADE_REQUIRED, PRECONDITION_CHANGED, TICKET_EXPIRED,
                    TICKET_RETIRED, INSTANCE_CHANGED, TRIGGER_CONSUMED, OPERATION_CONFLICT,
                    NO_QUORUM_EVIDENCE, INVALID_TICKET, UNKNOWN_OUTCOME -> 6;
            default -> 7;
        };
    }
}
