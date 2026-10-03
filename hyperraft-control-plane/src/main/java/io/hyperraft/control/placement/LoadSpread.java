package io.hyperraft.control.placement;

/**
 * Minimum, maximum, arithmetic mean, and skew of one Node load dimension.
 */
public record LoadSpread(long minimum, long maximum, double average) {
    public LoadSpread {
        if (minimum < 0 || maximum < minimum || average < 0) {
            throw new IllegalArgumentException("invalid load spread");
        }
    }

    public long skew() {
        return maximum - minimum;
    }
}
