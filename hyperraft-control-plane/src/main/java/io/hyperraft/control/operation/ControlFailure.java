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
    private final OperationId blockingOperation;

    public ControlFailure(Code code) {
        this(code, null);
    }

    public ControlFailure(Code code, OperationId blockingOperation) {
        super(Objects.requireNonNull(code, "code").name());
        this.code = code;
        this.blockingOperation = blockingOperation;
    }

    public OperationId blockingOperation() {
        return blockingOperation;
    }

    public Code code() {
        return code;
    }
}
