package io.hyperraft.control.leadership;

import java.util.Objects;

/**
 * Carries a fixed safe reason without parsing transport or exception messages.
 */
public final class TransferControlFailure extends RuntimeException {
    private final TransferReason reason;

    public TransferControlFailure(TransferReason reason) {
        super(Objects.requireNonNull(reason).name());
        this.reason = reason;
    }

    public TransferReason reason() {
        return reason;
    }
}
