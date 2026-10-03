package io.hyperraft.runtime.state;

/**
 * Distinguishes a persisted command decode failure from a business apply failure.
 */
public final class CommandDecodeFailure extends IllegalStateException {
    public CommandDecodeFailure(Throwable cause) {
        super("unable to decode committed Command", cause);
    }
}
