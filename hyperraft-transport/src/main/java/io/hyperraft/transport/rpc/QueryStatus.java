package io.hyperraft.transport.rpc;

public enum QueryStatus {
    SUCCESS(1),
    NOT_LEADER(2),
    BACKPRESSURE(3),
    APPLY_FAILED(4),
    QUERY_FAILED(5),
    RESULT_ENCODE_FAILED(6),
    RESULT_TOO_LARGE(7),
    TIMEOUT(8),
    SERVER_STOPPED(9),
    UNKNOWN_GROUP(10),
    INVALID_REQUEST(11),
    LEADERSHIP_CHANGED(12),
    RESULT_DECODE_FAILED(13);

    private final int code;

    QueryStatus(int code) { this.code = code; }

    public int code() { return code; }

    public static QueryStatus fromCode(int code) {
        for (QueryStatus status : values()) {
            if (status.code == code) return status;
        }
        throw new IllegalArgumentException("unknown Query status: " + code);
    }
}
