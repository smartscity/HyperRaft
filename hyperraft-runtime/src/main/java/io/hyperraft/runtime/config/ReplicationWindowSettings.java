package io.hyperraft.runtime.config;

/**
 * Immutable experimental per-peer replication resource limits.
 *
 * <p>The default retains one batch. A finite byte budget limits retained payload
 * and record overhead independently of the request count; no worker is allocated.
 */
public record ReplicationWindowSettings(int maxRequests, int maxBytes) {
    public ReplicationWindowSettings {
        if ((maxRequests != 1 && maxRequests != 2 && maxRequests != 4 && maxRequests != 8)
                || maxBytes < 48 * 1024 || maxBytes > 8 * 48 * 1024) {
            throw new IllegalArgumentException("replication window outside supported bounds");
        }
    }

    public static ReplicationWindowSettings defaults() {
        return new ReplicationWindowSettings(1, 48 * 1024);
    }
}
