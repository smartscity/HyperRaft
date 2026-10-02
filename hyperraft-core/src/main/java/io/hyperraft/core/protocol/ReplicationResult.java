package io.hyperraft.core.protocol;

public record ReplicationResult(long term, boolean success) {
    public ReplicationResult {
        if (term < 0) {
            throw new IllegalArgumentException("term");
        }
    }
}
