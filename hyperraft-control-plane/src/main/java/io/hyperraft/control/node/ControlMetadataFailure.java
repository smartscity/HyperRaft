package io.hyperraft.control.node;

/**
 * Durable Control intent is unavailable or corrupt; drain admission fails closed.
 */
public final class ControlMetadataFailure extends IllegalStateException {
    public ControlMetadataFailure(String message) {
        super(message);
    }

    public ControlMetadataFailure(String message, Throwable cause) {
        super(message, cause);
    }
}
