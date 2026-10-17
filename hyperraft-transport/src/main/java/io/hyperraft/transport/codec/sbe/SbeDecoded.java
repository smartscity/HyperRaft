package io.hyperraft.transport.codec.sbe;

/**
 * Returns a business value and the body bytes actually consumed by its decoder.
 *
 * <p>Null is permitted only for result mappings that explicitly encode it.
 * Consumption is checked against the complete bounded body by the framework.
 */
public record SbeDecoded<T>(T value, int consumedBytes) {
    public SbeDecoded {
        if (consumedBytes < 0) {
            throw new IllegalArgumentException("negative SBE consumption");
        }
    }
}
