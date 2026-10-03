package io.hyperraft.client.admin;

import java.util.Objects;

/**
 * Local control request admission, routing, or transport failure.
 *
 * <p>TRANSPORT and TIMEOUT do not prove the remote operation had no effect.
 */
public final class ControlClientFailure extends IllegalStateException {
    public enum Reason { UNKNOWN_NODE, BACKPRESSURE, TIMEOUT, TRANSPORT, STOPPED }

    private final Reason reason;

    public ControlClientFailure(Reason reason) {
        this(reason, null);
    }

    public ControlClientFailure(Reason reason, Throwable cause) {
        super(Objects.requireNonNull(reason, "reason").name(), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
