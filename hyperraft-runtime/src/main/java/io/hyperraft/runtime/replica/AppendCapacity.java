package io.hyperraft.runtime.replica;

/**
 * Remaining retained-entry credits available to the single admission owner.
 *
 * <p>The inbox uses both limits before transferring requests out of ingress.
 */
record AppendCapacity(int entries, long bytes) {
    static final AppendCapacity NONE = new AppendCapacity(0, 0);

    boolean available() {
        return entries > 0 && bytes >= 33;
    }
}
