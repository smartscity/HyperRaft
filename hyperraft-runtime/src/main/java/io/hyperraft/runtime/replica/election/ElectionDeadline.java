package io.hyperraft.runtime.replica.election;

import io.hyperraft.runtime.config.ElectionConfig;

import lombok.RequiredArgsConstructor;

import java.util.concurrent.ThreadLocalRandom;

/**
 * One election timeout; the owner chooses when protocol transitions reset it.
 */
@RequiredArgsConstructor
final class ElectionDeadline {
    private final ElectionConfig config;
    private long expiresAt;

    void reset() {
        expiresAt =
                System.nanoTime()
                        + ThreadLocalRandom.current()
                                .nextLong(
                                        config.timeoutMin().toNanos(),
                                        config.timeoutMax().toNanos());
    }

    long expiresAt() {
        return expiresAt;
    }

    boolean expired(long now) {
        return now >= expiresAt;
    }
}
