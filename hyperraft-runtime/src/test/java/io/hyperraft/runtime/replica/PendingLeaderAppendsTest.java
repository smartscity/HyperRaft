package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class PendingLeaderAppendsTest {
    @Test
    void reservationRunsAheadOfDurabilityAndCoalescesSmallAdmissions() {
        var pending = new PendingLeaderAppends(settings(2));
        var first = request(1);
        assertEquals(11, pending.reserve(List.of(first), 3, 10).getFirst().index());
        var active = pending.take(3, 10);
        var second = request(1);
        var third = request(1);
        assertEquals(12, pending.reserve(List.of(second), 3, 10).getFirst().index());
        assertEquals(13, pending.reserve(List.of(third), 3, 10).getFirst().index());
        assertFalse(first.result().isDone());
        assertFalse(second.result().isDone());
        active.complete();
        var next = pending.take(3, 11);
        assertEquals(List.of(12L, 13L), next.entries().stream().map(LogEntry::index).toList());
        next.complete();
        assertEquals(13, third.result().join().index());
    }

    @Test
    void boundsCountAndRetainsReceiptsUntilFailure() {
        var pending = new PendingLeaderAppends(settings(1));
        var first = request(1);
        var second = request(1);
        pending.reserve(List.of(first), 1, 0);
        assertTrue(pending.hasCapacity());
        pending.reserve(List.of(second), 1, 0);
        assertFalse(pending.hasCapacity());
        assertThrows(RuntimeFailure.class, () -> pending.reserve(List.of(request(1)), 1, 0));
        var failure = new IllegalStateException("stop");
        pending.fail(failure);
        assertTrue(first.result().isCompletedExceptionally());
        assertTrue(second.result().isCompletedExceptionally());
        assertTrue(pending.hasCapacity());
    }

    @Test
    void byteBudgetAndStorageBatchLimitRemainBounded() {
        var settings = new AppendSettings(16, 1_000_000, 4, 32768 + 33, Duration.ZERO);
        var pending = new PendingLeaderAppends(settings);
        var first = request(32768);
        var second = request(32768);
        pending.reserve(List.of(first), 1, 0);
        pending.reserve(List.of(second), 1, 0);
        assertFalse(pending.hasCapacity());
        assertThrows(RuntimeFailure.class, () -> pending.reserve(List.of(request(1)), 1, 0));
        assertEquals(1, pending.take(1, 0).entries().size());
        assertEquals(2, pending.take(1, 1).entries().getFirst().index());
    }

    @Test
    void termOrInterveningDurableMutationRejectsOldReservations() {
        var pending = new PendingLeaderAppends(settings(2));
        var old = request(1);
        pending.reserve(List.of(old), 1, 10);
        assertNull(pending.take(2, 10));
        assertTrue(old.result().isCompletedExceptionally());
        var next = request(1);
        assertEquals(6, pending.reserve(List.of(next), 2, 5).getFirst().index());
        assertNull(pending.take(2, 6));
        assertTrue(next.result().isCompletedExceptionally());
        assertEquals(7, pending.reserve(List.of(request(1)), 2, 6).getFirst().index());
    }

    @Test
    void activeFailureAndQueuedStopCannotBecomeSuccessfulLater() {
        var pending = new PendingLeaderAppends(settings(2));
        var activeReceipt = request(1);
        pending.reserve(List.of(activeReceipt), 1, 0);
        var active = pending.take(1, 0);
        var queued = request(1);
        pending.reserve(List.of(queued), 1, 0);
        var failure = new IllegalStateException("disk failure");
        active.fail(failure);
        pending.fail(failure);
        active.complete();
        assertTrue(activeReceipt.result().isCompletedExceptionally());
        assertTrue(queued.result().isCompletedExceptionally());
    }

    private static AppendSettings settings(int count) {
        return new AppendSettings(16, 1_000_000, count, 49152, Duration.ZERO);
    }

    private static ReplicaInbox.Append request(int bytes) {
        return new ReplicaInbox.Append(new byte[bytes], new CompletableFuture<>(), null, -1);
    }
}
