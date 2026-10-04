package io.hyperraft.transport.rpc;

/**
 * Safe bounded summary of one locally durable Snapshot descriptor.
 *
 * <p>It carries no Snapshot payload, path, or application state.
 */
public record AdminSnapshotView(boolean present, long lastIncludedIndex,
                                long lastIncludedTerm, long payloadBytes) {
    public AdminSnapshotView {
        if (lastIncludedIndex < 0 || lastIncludedTerm < 0 || payloadBytes < 0
                || (!present && (lastIncludedIndex != 0
                        || lastIncludedTerm != 0 || payloadBytes != 0))) {
            throw new IllegalArgumentException("invalid Snapshot view");
        }
    }

    public static AdminSnapshotView absent() {
        return new AdminSnapshotView(false, 0, 0, 0);
    }
}
