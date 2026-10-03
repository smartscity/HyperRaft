package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

final class ApplyGroupTest {
    @Test
    void missingCommittedEntryStopsAtTheMissingIndex() {
        List<Long> applied = new ArrayList<>();
        ApplyGroup group = new ApplyGroup(new GroupId("group-a"),
                new MissingCommittedEntryLog(), entry -> applied.add(entry.index()), 0);

        group.applyCommitted(() -> true, Integer.MAX_VALUE);
        group.applyCommitted(() -> true, Integer.MAX_VALUE);

        assertEquals(List.of(1L), applied);
        assertEquals(1, group.view(false).appliedIndex());
        assertEquals(ApplyStatus.APPLY_FAILED, group.view(false).status());
        assertEquals(2, group.view(false).failedIndex());
        assertTrue(group.view(false).failure().contains("MISSING_COMMITTED_ENTRY"));
        assertEquals(3, group.view(false).commitIndex());
    }

    private static final class MissingCommittedEntryLog implements LogStorage {
        @Override
        public Optional<LogEntry> entry(long index) {
            if (index == 2 || index < 1 || index > 3) {
                return Optional.empty();
            }
            return Optional.of(new LogEntry(index, 1, new byte[] {(byte) index}));
        }

        @Override
        public long lastIndex() {
            return 3;
        }

        @Override
        public long lastTerm() {
            return 1;
        }

        @Override
        public long commitIndex() {
            return 3;
        }

        @Override
        public void append(LogEntry entry) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void append(List<LogEntry> entries) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<LogEntry> entries(long fromInclusive, long toInclusive) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void truncateSuffix(long lastIndexKept) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void commit(long index) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void replaceSuffix(long lastIndexKept, List<LogEntry> replacement,
                                  long newCommitIndex) {
            throw new UnsupportedOperationException();
        }
    }
}
