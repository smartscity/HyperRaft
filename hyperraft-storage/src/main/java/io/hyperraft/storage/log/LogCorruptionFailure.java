package io.hyperraft.storage.log;

/**
 * Identifies a corrupt segmented log without inspecting exception text.
 *
 * <p>It retains the historical {@link IllegalStateException} contract while
 * allowing recovery and observability boundaries to classify the failure.
 */
public final class LogCorruptionFailure extends IllegalStateException {
    LogCorruptionFailure(String detail) {
        super("CORRUPT_LOG: " + detail);
    }
}
