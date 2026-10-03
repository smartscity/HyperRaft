package io.hyperraft.control.placement;

/**
 * Replica counts by consensus role on one Node.
 */
public record NodeLoad(long voters, long learners) {
    public NodeLoad {
        if (voters < 0 || learners < 0 || voters > Long.MAX_VALUE - learners) {
            throw new IllegalArgumentException("invalid Node replica counts");
        }
    }

    public long total() {
        return voters + learners;
    }
}
