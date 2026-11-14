package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.storage.log.LogStorage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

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
    void completionObservesPublishedApplyAndAdministrativeProgress() {
        var log = new CommittedAheadLog();
        ApplyGroup group = new ApplyGroup(new GroupId("notified"), log, entry -> {}, 0);
        var calls = new AtomicInteger();
        try (var result = group.reserveWrite(Long.MAX_VALUE, () -> true)) {
            result.bind(log.entry(1).orElseThrow());
            result.onCompletion(() -> {
                assertEquals(1, group.view(false).appliedIndex());
                assertEquals(1, group.progress().appliedIndex());
                calls.incrementAndGet();
            });
            group.applyCommitted(() -> true, 1);
            assertEquals(1, calls.get());
        }
    }

    @Test
    void applyFailureNotifiesUnboundWaitersWithoutAdvancingFailedIndex() {
        ApplyGroup group = new ApplyGroup(new GroupId("failed"), new CommittedAheadLog(),
                entry -> { throw new IllegalStateException("injected"); }, 0);
        try (var result = group.reserveWrite(Long.MAX_VALUE, () -> true)) {
            var calls = new AtomicInteger();
            result.onCompletion(() -> {
                assertEquals(ApplyStatus.APPLY_FAILED, group.view(false).status());
                assertEquals(0, group.progress().appliedIndex());
                calls.incrementAndGet();
            });
            group.applyCommitted(() -> true, 1);
            assertEquals(1, calls.get());
        }
    }

    @Test
    void firstResultIsPublishedBeforeLaterBusinessAndFailureDoesNotUndoItsProgress() {
        var log = new CommittedAheadLog();
        var notified = new AtomicInteger();
        var observedStatuses = new ArrayList<ApplyStatus>();
        ApplyGroup group = new ApplyGroup(new GroupId("early-result"), log, entry -> {
            if (entry.index() == 2) {
                assertEquals(1, notified.get(), "first result must not wait for batch tail");
                throw new IllegalStateException("later business fails");
            }
        }, 0);
        try (var first = group.reserveWrite(Long.MAX_VALUE, () -> true);
             var second = group.reserveWrite(Long.MAX_VALUE, () -> true)) {
            first.bind(log.entry(1).orElseThrow());
            second.bind(log.entry(2).orElseThrow());
            first.onCompletion(() -> {
                assertEquals(1, group.view(false).appliedIndex());
                assertEquals(1, group.progress().appliedIndex());
                observedStatuses.add(group.view(false).status());
                notified.incrementAndGet();
            });
            var invalidated = new AtomicInteger();
            second.onCompletion(invalidated::incrementAndGet);
            group.applyCommitted(() -> true, 2);
            assertEquals(List.of(ApplyStatus.RUNNING, ApplyStatus.APPLY_FAILED), observedStatuses,
                    "the unretired first waiter observes both its Apply and the later invalidation");
            assertEquals(2, notified.get());
            assertEquals(1, invalidated.get());
            assertEquals(1, group.view(false).appliedIndex());
            assertEquals(2, group.view(false).failedIndex());
            assertEquals(ApplyStatus.APPLY_FAILED, group.view(false).status());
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
