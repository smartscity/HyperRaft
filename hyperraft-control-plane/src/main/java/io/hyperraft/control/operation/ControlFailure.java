package io.hyperraft.control.operation;

import java.util.Objects;

/**
 * Typed safe failure at the Control application boundary.
 *
 * <p>External adapters use only {@link #code()} and a fixed safe message;
 * underlying exception details remain in diagnostics.
 */
public final class ControlFailure extends RuntimeException {
    public enum Code {
        INVALID_REQUEST,
        NOT_FOUND,
        VIEW_EXPIRED,
        NOT_LEADER,
        OPERATION_CONFLICT,
        BACKPRESSURE,
        TARGET_UNAVAILABLE,
        TIMEOUT,
        INDETERMINATE,
        INTERNAL_ERROR,
        STOPPED
    }

    private final Code code;

    public ControlFailure(Code code) {
        super(Objects.requireNonNull(code, "code").name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
