package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.Arrays;
import java.util.List;

/**
 * Bounded index of immutable records in the active publication journal.
 *
 * <p>Only the storage owner appends. The journal checks byte and entry capacity
 * before the owner exposes entries. A concurrent term reader needs only the
 * published prefix. A checkpoint installs a new tail instead of clearing the
 * previous one under a reader.
 */
final class JournalTail {
    private final long base;
    private volatile LogEntry[] entries = new LogEntry[32];
    private volatile int size;

    JournalTail(long base) {
        this.base = base;
    }

    long base() {
        return base;
    }

    void add(List<LogEntry> appended) {
        int start = size;
        int next = Math.addExact(start, appended.size());
        if (next > entries.length) {
            entries = Arrays.copyOf(entries, Math.min(JournalWatermark.MAX_ENTRIES,
                    Math.max(next, entries.length * 2)));
        }
        var target = entries;
        for (var entry : appended) {
            if (entry.index() != base + start + 1) {
                throw LogRecordCodec.corrupt("noncontiguous journal tail");
            }
            target[start++] = entry;
        }
        size = next;
    }

    boolean contains(long index) {
        long offset = index - base - 1;
        return offset >= 0 && offset < size;
    }

    LogEntry get(long index) {
        if (!contains(index)) {
            throw LogRecordCodec.corrupt("missing journal entry");
        }
        return entries[(int) (index - base - 1)];
    }

    /**
     * A view for synchronous storage-owner use only.
     */
    List<LogEntry> records() {
        return Arrays.asList(entries).subList(0, size);
    }
}
