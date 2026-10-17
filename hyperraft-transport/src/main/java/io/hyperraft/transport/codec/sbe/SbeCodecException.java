package io.hyperraft.transport.codec.sbe;

/**
 * Describes a rejected SBE payload or application adapter failure.
 *
 * <p>The failure is local to a codec call and does not imply business rollback.
 */
public final class SbeCodecException extends IllegalArgumentException {
    /**
     * Stable categories for callers that need to distinguish codec failures.
     */
    public enum Reason {
        UNKNOWN_TYPE,
        SCHEMA_MISMATCH,
        MALFORMED_PAYLOAD,
        SIZE_LIMIT,
        VALUE_TYPE,
        ADAPTER_FAILURE
    }

    private final Reason reason;

    SbeCodecException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    SbeCodecException(Reason reason, String message, RuntimeException cause) {
        super(message, cause);
        this.reason = reason;
    }

    /**
     * Returns the failure category without parsing exception text.
     */
    public Reason reason() {
        return reason;
    }
}
