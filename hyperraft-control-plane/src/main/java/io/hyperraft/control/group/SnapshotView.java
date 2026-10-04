package io.hyperraft.control.group;

/**
 * Safe immutable summary of one locally durable Group Snapshot.
 */
public record SnapshotView(boolean present, long lastIncludedIndex,
                           long lastIncludedTerm, long payloadBytes) {
    public SnapshotView {
        if (lastIncludedIndex < 0 || lastIncludedTerm < 0 || payloadBytes < 0
                || (!present && (lastIncludedIndex != 0
                        || lastIncludedTerm != 0 || payloadBytes != 0))) {
            throw new IllegalArgumentException("invalid Snapshot view");
        }
    }
}
