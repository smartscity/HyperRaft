package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.log.LogWriteBuffers;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Owns the bounded set of log handles opened for this Server's hosted Groups.
 *
 * <p>The lifecycle caller drains Replica, Snapshot and State work before release.
 * Closing handles does not delete durable files. The collection owns no worker
 * and never closes a caller-supplied log outside Server assembly.
 */
final class HostedLogs implements AutoCloseable {
    private final Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
    private final int capacity;
    private final LogWriteBuffers writeBuffers = new LogWriteBuffers(4);
    private boolean closed;

    HostedLogs(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("hosted log capacity");
        }
        this.capacity = capacity;
    }

    /**
     * Transfers a newly opened Group log after its assembly succeeds.
     */
    synchronized void retain(GroupId group, LogStorage log) {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(log, "log");
        requireAvailable(group);
        logs.put(group, log);
    }

    /**
     * Rejects duplicate ownership before another writer opens the same files.
     */
    synchronized void requireAvailable(GroupId group) {
        if (closed || logs.size() >= capacity || logs.containsKey(group)) {
            throw new IllegalStateException("hosted log capacity, identity or lifecycle violation");
        }
    }

    synchronized Map<GroupId, LogStorage> view() {
        return Map.copyOf(logs);
    }

    /**
     * Supplies the same node-owned budget to static and dynamically hosted logs.
     */
    synchronized LogWriteBuffers writeBuffers() {
        if (closed) {
            throw new IllegalStateException("hosted logs closed");
        }
        return writeBuffers;
    }

    /**
     * Closes one retired lifetime before its files may be removed or reopened.
     */
    synchronized void release(GroupId group) {
        LogStorage log = logs.remove(group);
        if (log != null) {
            log.close();
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        // Callers have drained storage. Reject an early close before retiring any log.
        writeBuffers.close();
        closed = true;
        RuntimeException failure = null;
        for (LogStorage log : logs.values()) {
            try {
                log.close();
            } catch (RuntimeException cause) {
                if (failure == null) {
                    failure = cause;
                } else {
                    failure.addSuppressed(cause);
                }
            }
        }
        logs.clear();
        if (failure != null) {
            throw failure;
        }
    }
}
