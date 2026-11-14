package io.hyperraft.server.write;

/**
 * Retains a local completion-registration failure after append was attempted.
 *
 * <p>The command may have been accepted. This failure is not evidence of
 * admission backpressure and must not invite a retry on that assumption.
 */
final class WriteRegistrationFailure extends RuntimeException {
    WriteRegistrationFailure(RuntimeException cause) {
        super("Write completion registration failed after append attempt", cause);
    }
}
