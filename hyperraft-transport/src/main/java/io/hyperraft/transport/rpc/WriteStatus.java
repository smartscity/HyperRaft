package io.hyperraft.transport.rpc;

public enum WriteStatus {
    SUCCESS(1),
    NOT_LEADER(2),
    BACKPRESSURE(3),
    APPLY_FAILED(4),
    UNKNOWN_OUTCOME(5),
    SERVER_STOPPED(6),
    UNKNOWN_GROUP(7),
    INVALID_REQUEST(8),
    RESULT_ENCODE_FAILED(9),
    RESULT_DECODE_FAILED(10);

    private final int code;

    WriteStatus(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static WriteStatus fromCode(int code) {
        for (WriteStatus status : values()) {
            if (status.code == code) return status;
        }
        throw new IllegalArgumentException("unknown write status: " + code);
    }
}
