package io.hyperraft.transport.peer;

public enum MessageType {
    VOTE(1),
    VOTE_RESULT(2),
    REPLICATION(3),
    REPLICATION_RESULT(4),
    INSTALL_SNAPSHOT(5),
    INSTALL_SNAPSHOT_RESULT(6),
    TIMEOUT_NOW(7);

    private final int code;

    MessageType(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static MessageType fromCode(int code) {
        for (MessageType type : values()) {
            if (type.code == code) {
                return type;
            }
        }
        throw new IllegalArgumentException("unknown peer message type: " + code);
    }
}
