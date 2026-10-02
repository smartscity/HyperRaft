package io.hyperraft.core.protocol;

public record ReplicationResult(long term, boolean success,
                                long matchIndex, long conflictIndex) {
    public ReplicationResult {
        if (term < 0 || matchIndex < 0 || conflictIndex < 0) {
            throw new IllegalArgumentException("negative replication result field");
        }
    }

    public ReplicationResult(long term, boolean success) {
        this(term, success, 0, 0);
    }
}
