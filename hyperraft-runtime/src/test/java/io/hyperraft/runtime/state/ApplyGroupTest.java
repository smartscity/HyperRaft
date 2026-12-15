package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.storage.log.LogStorage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class ApplyGroupTest {
    @Test
    void captureUsesAppliedIndexWhenCommitIsAhead() {
        AtomicInteger state = new AtomicInteger();
        ApplyGroup group = new ApplyGroup(new GroupId("group-a"),
                new CommittedAheadLog(), entry -> state.incrementAndGet(), 0);
        group.applyCommitted(() -> true, 1);

        SnapshotCapture captured = group.capture(new SnapshotStateMachine() {
            @Override
            @SuppressWarnings("unchecked")
        public <R> R apply(Command<R> command) {
            return null;
        }

            @Override
            public <R> R query(Query<R> query) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SnapshotImage capture() {
                int completeState = state.get();
                return destination -> destination.write(completeState);
            }

            @Override
            public SnapshotImage readSnapshot(InputStream source) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void restore(SnapshotImage image) {
                throw new UnsupportedOperationException();
            }
        });

        assertEquals(1, captured.lastIncludedIndex());
        assertEquals(2, captured.lastIncludedTerm());
        assertEquals(2, group.view(false).commitIndex());
        assertEquals(1, state.get());
        assertFalse(group.beginInstall(1));
        assertEquals(ApplyStatus.RUNNING, group.view(false).status());
        assertTrue(group.beginInstall(2));
        assertEquals(ApplyStatus.INSTALLING, group.view(false).status());
        assertEquals(RuntimeFailure.Reason.BACKPRESSURE,
                assertThrows(RuntimeFailure.class,
                        () -> group.query(() -> state.get(), Long.MAX_VALUE)).reason());
        group.applyCommitted(() -> true, 2);
        assertEquals(1, state.get());
    }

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

    @Test
    void batchReadsStayInsideBothThePublishedPrefixAndDrainBudget() {
        var log = new HotLog(36);
        var applied = new ArrayList<Long>();
        var group = cached(log, entry -> applied.add(entry.index()));
        group.applyCommitted(() -> true, 34);
        assertEquals(List.of("1-32", "33-34"), log.ranges);
        assertEquals(34, group.view(false).appliedIndex());
        assertEquals(0, log.singles);
        group.applyCommitted(() -> true, Integer.MAX_VALUE);
        assertEquals(List.of("1-32", "33-34", "35-36"), log.ranges);
        assertEquals(36, group.view(false).appliedIndex());
        assertEquals(java.util.stream.LongStream.rangeClosed(1, 36).filter(i -> i != 2 && i != 3)
                .boxed().toList(), applied);
    }

    @Test
    void interruptedDrainDropsItsCursorAndRechecksThePublishedPrefix() {
        var log = new HotLog(5);
        var applied = new ArrayList<Long>();
        var group = cached(log, entry -> applied.add(entry.index()));
        group.applyCommitted(applied::isEmpty, 32);
        assertEquals(1, group.view(false).appliedIndex());
        log.committed = 7;
        group.applyCommitted(() -> true, 32);
        assertEquals(List.of("1-5", "2-7"), log.ranges);
        assertEquals(List.of(1L, 4L, 5L, 6L, 7L), applied);
    }

    @Test
    void laterCommitIsReadOnlyAfterTheCurrentRange() {
        var log = new HotLog(4);
        var group = cached(log, entry -> log.committed = 6);
        group.applyCommitted(() -> true, 6);
        assertEquals(List.of("1-4", "5-6"), log.ranges);
        assertEquals(6, group.view(false).appliedIndex());
    }

    @Test
    void stoppedOrFailedGroupDoesNotApplyTheRestOfAHit() {
        var log = new HotLog(16);
        var group = cached(log, entry -> {
            if (entry.index() == 4) {
                throw new IllegalStateException("failed transfer");
            }
        });
        group.applyCommitted(() -> true, 16);
        group.applyCommitted(() -> true, 16);
        assertEquals(List.of("1-16"), log.ranges);
        assertEquals(3, group.view(false).appliedIndex());
        assertEquals(4, group.view(false).failedIndex());
        assertTrue(group.view(false).failure().contains("APPLIER_FAILURE"));
        var stopped = cached(log, entry -> {});
        stopped.stop();
        stopped.applyCommitted(() -> true, 16);
        assertEquals(0, stopped.view(false).appliedIndex());
        assertEquals(List.of("1-16"), log.ranges);
    }

    @Test
    void iteratorFailureStopsAtExactEntryAndPreservesEarlierProgress() {
        var log = new HotLog(6) {
            @Override
            public Iterator<LogEntry> tryReadCommittedBatch(long from, long to) {
                return java.util.stream.LongStream.rangeClosed(from, to).mapToObj(index -> {
                    if (index == 2) {
                        throw new IllegalStateException("poisoned log");
                    }
                    return data(index);
                }).iterator();
            }
        };
        var group = cached(log, entry -> {});
        group.applyCommitted(() -> true, 6);
        assertEquals(1, group.view(false).appliedIndex());
        assertEquals(2, group.view(false).failedIndex());
        assertTrue(group.view(false).failure().contains("APPLY_STORAGE_FAILURE"));
        assertEquals(0, log.singles);
    }

    @Test
    void missKeepsExactMissingEntryAndDoesNotProbeTheSameRangeTwice() {
        var applied = new ArrayList<Long>();
        var group = cached(new MissingCommittedEntryLog(), entry -> applied.add(entry.index()));
        group.applyCommitted(() -> true, 12);
        assertEquals(List.of(1L), applied);
        assertEquals(2, group.view(false).failedIndex());
        assertTrue(group.view(false).failure().contains("MISSING_COMMITTED_ENTRY"));
        var misses = new AtomicInteger();
        var cold = new HotLog(6) {
            @Override
            public Iterator<LogEntry> tryReadCommittedBatch(long from, long to) {
                misses.incrementAndGet();
                return java.util.Collections.emptyIterator();
            }
        };
        cached(cold, entry -> {}).applyCommitted(() -> true, 6);
        assertEquals(1, misses.get());
        assertEquals(6, cold.singles);
    }

    @Test
    void defaultAndIsolatedSingleEntryNeverRequestRanges() {
        var log = new HotLog(4);
        var group = new ApplyGroup(new GroupId("single"), log, entry -> {}, 0);
        group.applyCommitted(() -> true, 4);
        cached(log, entry -> {}).applyCommitted(() -> true, 1);
        assertEquals(5, log.singles);
        assertTrue(log.ranges.isEmpty());
    }

    private static ApplyGroup cached(LogStorage log, CommittedEntryApplier applier) {
        String key = "hyperraft.experimental.applyBatchRead";
        String old = System.setProperty(key, "true");
        try {
            return new ApplyGroup(new GroupId("cached"), log, applier, 0);
        } finally {
            if (old == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, old);
            }
        }
    }

    private static LogEntry data(long index) {
        if (index == 2) {
            return new LogEntry(index, 1, LogEntryKind.NO_OP, new byte[0]);
        }
        if (index == 3) {
            return new LogEntry(index, 1, LogEntryKind.CONFIGURATION, new byte[] {1});
        }
        return new LogEntry(index, 1, new byte[] {(byte) index});
    }

    private static class HotLog extends MissingCommittedEntryLog {
        private final List<String> ranges = new ArrayList<>();
        long committed;
        int singles;

        HotLog(long committed) {
            this.committed = committed;
        }

        @Override
        public long commitIndex() {
            return committed;
        }

        @Override
        public long lastIndex() {
            return committed;
        }

        @Override
        public Iterator<LogEntry> tryReadCommittedBatch(long from, long to) {
            ranges.add(from + "-" + to);
            return java.util.stream.LongStream.rangeClosed(from, to).mapToObj(ApplyGroupTest::data).iterator();
        }

        @Override
        public Optional<LogEntry> entry(long index) {
            singles++;
            return Optional.of(data(index));
        }
    }

    private static class MissingCommittedEntryLog implements LogStorage {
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

    private static final class CommittedAheadLog extends MissingCommittedEntryLog {
        @Override
        public Optional<LogEntry> entry(long index) {
            return index >= 1 && index <= 2
                    ? Optional.of(new LogEntry(index, 2, new byte[] {(byte) index}))
                    : Optional.empty();
        }

        @Override
        public long commitIndex() {
            return 2;
        }
    }
}
