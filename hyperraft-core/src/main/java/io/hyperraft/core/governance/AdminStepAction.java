package io.hyperraft.core.governance;

/**
 * Governed membership or local-hosting action; elections remain in the S1 protocol.
 */
public enum AdminStepAction {
    MEMBERSHIP(1),
    ENSURE_REPLICA(2),
    DESTROY_REPLICA(3);

    private final int code;

    AdminStepAction(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static AdminStepAction fromCode(int code) {
        return switch (code) {
            case 1 -> MEMBERSHIP;
            case 2 -> ENSURE_REPLICA;
            case 3 -> DESTROY_REPLICA;
            default -> throw new IllegalArgumentException("unknown governed action");
        };
    }
}
