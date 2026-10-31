package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * Owns a replica-local, bounded working set of immutable durable log entries.
 *
 * <p>The short monitor protects only references, FIFO eviction and payload-byte
 * accounting. No I/O or external callback runs under it. The storage owner must
 * invalidate removed identities before reusing their indices and must validate
 * authoritative retained/committed bounds before allowing a lock-independent read.
 * This working set is never a recovery source and owns no threads or file handles.
 */
final class RecentLogEntries {
    private final int maxEntries;
    private final long maxPayloadBytes;
    private final LinkedHashMap<Long, LogEntry> entries = new LinkedHashMap<>();
    private long payloadBytes;

    /**
     * Creates an initially empty working set with independently bounded payload
     * bytes and structural entry count.
     */
    RecentLogEntries(int maxEntries, long maxPayloadBytes) {
        if (maxEntries < 1 || maxPayloadBytes < 1) {
            throw new IllegalArgumentException("recent log bounds must be positive");
        }
        this.maxEntries = maxEntries;
        this.maxPayloadBytes = maxPayloadBytes;
    }

    /**
     * Returns the immutable identity, or null on a miss; access does not refresh
     * FIFO order or retain an additional payload copy.
     */
    synchronized LogEntry entry(long index) {
        return entries.get(index);
    }

    /**
     * Returns a complete contiguous immutable view, or null on any miss.
     *
     * <p>The caller validates authoritative bounds. Allocation is limited to the
     * working-set entry count; a larger range immediately takes the storage path.
     */
    synchronized List<LogEntry> entries(long from, long to) {
        long count = to - from + 1;
        if (count < 1 || count > maxEntries) {
            return null;
        }
        List<LogEntry> result = new ArrayList<>((int) count);
        for (int offset = 0; offset < count; offset++) {
            LogEntry entry = entries.get(from + offset);
            if (entry == null) {
                return null;
            }
            result.add(entry);
        }
        return List.copyOf(result);
    }

    /**
     * Retains one successfully durable identity, evicting oldest insertions until
     * both bounds hold. Oversized payloads bypass this working set.
     */
    synchronized void retain(LogEntry entry) {
        LogEntry previous = entries.get(entry.index());
        if (previous != null) {
            if (!previous.equals(entry)) {
                throw new IllegalStateException("cached log identity was not invalidated");
            }
            return;
        }
        if (entry.payloadLength() > maxPayloadBytes) {
            return;
        }
        while (entries.size() >= maxEntries || payloadBytes + entry.payloadLength() > maxPayloadBytes) {
            evictOldest();
        }
        entries.put(entry.index(), entry);
        payloadBytes += entry.payloadLength();
    }

    private void evictOldest() {
        payloadBytes -= entries.pollFirstEntry().getValue().payloadLength();
    }

    /**
     * Releases identities that no longer belong to the retained suffix.
     */
    synchronized void truncateAfter(long index) {
        entries.entrySet().removeIf(entry -> {
            if (entry.getKey() > index) {
                payloadBytes -= entry.getValue().payloadLength();
                return true;
            }
            return false;
        });
    }

    /**
     * Releases identities covered by a durable snapshot boundary.
     */
    synchronized void compactThrough(long index) {
        entries.entrySet().removeIf(entry -> {
            if (entry.getKey() <= index) {
                payloadBytes -= entry.getValue().payloadLength();
                return true;
            }
            return false;
        });
    }

    /**
     * Discards all derived state before snapshot identity changes.
     */
    synchronized void clear() {
        entries.clear();
        payloadBytes = 0;
    }
}
