package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class RecentLogEntriesTest {
    @Test
    void boundsEntryCountEvenForEmptyPayloadsAndDoesNotRefreshOnRead() {
        RecentLogEntries recent = new RecentLogEntries(2, 8);
        recent.retain(new LogEntry(1, 1, new byte[0]));
        recent.retain(new LogEntry(2, 1, new byte[0]));
        assertNotNull(recent.entry(1));
        recent.retain(new LogEntry(3, 1, new byte[0]));
        assertNull(recent.entry(1));
        assertEquals(List.of(2L, 3L), recent.entries(2, 3).stream().map(LogEntry::index).toList());
        assertNull(recent.entries(1, 3));
    }

    @Test
    void byteBudgetOversizedBypassAndInvalidationPreserveAccounting() {
        RecentLogEntries recent = new RecentLogEntries(8, 3);
        recent.retain(new LogEntry(1, 1, new byte[2]));
        recent.retain(new LogEntry(2, 1, new byte[2]));
        assertNull(recent.entry(1));
        recent.retain(new LogEntry(3, 1, new byte[4]));
        assertNull(recent.entry(3));
        assertNotNull(recent.entry(2));
        recent.truncateAfter(1);
        recent.retain(new LogEntry(2, 2, new byte[3]));
        assertEquals(2, recent.entry(2).term());
        recent.compactThrough(2);
        recent.retain(new LogEntry(3, 2, new byte[3]));
        assertNotNull(recent.entry(3));
        recent.clear();
        assertNull(recent.entry(3));
        recent.retain(new LogEntry(4, 3, new byte[3]));
        assertNotNull(recent.entry(4));
    }

    @Test
    void immutableIdentityAndCompleteRangePreventBufferReuseOrPartialReads() {
        RecentLogEntries recent = new RecentLogEntries(4, 16);
        byte[] source = {1};
        recent.retain(new LogEntry(1, 2, source));
        source[0] = 9;
        recent.entry(1).payload()[0] = 8;
        assertArrayEquals(new byte[] {1}, recent.entry(1).payload());
        recent.retain(new LogEntry(3, 2, new byte[] {3}));
        assertNull(recent.entries(1, 3));
        recent.retain(new LogEntry(2, 2, new byte[] {2}));
        assertEquals(List.of(1L, 2L, 3L), recent.entries(1, 3).stream().map(LogEntry::index).toList());
        assertThrows(UnsupportedOperationException.class, () -> recent.entries(1, 3).clear());
        assertThrows(IllegalStateException.class,
                () -> recent.retain(new LogEntry(1, 3, new byte[] {1})));
        recent.truncateAfter(0);
        recent.retain(new LogEntry(1, 3, new byte[] {1}));
        assertEquals(3, recent.entry(1).term());
    }
}
