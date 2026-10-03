package io.hyperraft.client;

import io.hyperraft.transport.rpc.WriteStatus;
import java.util.Objects;

/**
 * Explicit write outcome, including the ambiguous UNKNOWN_OUTCOME status.
 */
public final class WriteFailure extends RuntimeException {
    private final WriteStatus status;

    public WriteFailure(WriteStatus status) {
        super(Objects.requireNonNull(status, "status").name());
        this.status = status;
    }

    public WriteStatus status() {
        return status;
    }
}
