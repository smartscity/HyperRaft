package io.hyperraft.transport.rpc;

/**
 * Stable bounded administration outcome codes for routed Control Clients.
 */
public enum AdminStatus {
    SUCCESS(0),
    INVALID_REQUEST(1),
    UNKNOWN_GROUP(2),
    NOT_LEADER(3),
    BACKPRESSURE(4),
    MEMBERSHIP_BUSY(5),
    TARGET_UNAVAILABLE(6),
    TIMEOUT(7),
    SERVER_STOPPED(8),
    CONFLICT(9),
    INTERNAL(10),
    REPLICA_BUSY(11);

    private final int code;

    AdminStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static AdminStatus fromCode(int code) {
        for (AdminStatus status : values()) {
            if (status.code == code) {
                return status;
            }
        }
        throw new IllegalArgumentException("unknown Admin status");
    }
}
