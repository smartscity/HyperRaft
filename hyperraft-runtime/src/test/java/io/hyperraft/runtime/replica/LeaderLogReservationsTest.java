package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.log.LogEntry;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class LeaderLogReservationsTest {
    @Test
    void logicalTailAdvancesWithoutDurabilityAndResetsAtNewTerm() {
        var reservations = new LeaderLogReservations();
        var first = request();
        var second = request();
        var a = reservations.reserve(List.of(first), 3, 10);
        var b = reservations.reserve(List.of(second), 3, 10);
        assertEquals(11, a.entries().getFirst().index());
        assertEquals(12, b.entries().getFirst().index());
        assertFalse(first.result().isDone());
        assertFalse(second.result().isDone());
        assertEquals(6, reservations.reserve(List.of(request()), 4, 5).entries().getFirst().index());
        assertEquals(21, reservations.reserve(List.of(request()), 4, 20).entries().getFirst().index());
    }

    @Test
    void immutableReceiptIdentityCannotResurrectAfterFailure() {
        var reservations = new LeaderLogReservations();
        var first = request();
        var second = request();
        var batch = reservations.reserve(List.of(first, second), 1, 0);
        assertThrows(UnsupportedOperationException.class, () -> batch.entries().clear());
        batch.fail(new IllegalStateException("shutdown"));
        batch.complete();
        assertTrue(first.result().isCompletedExceptionally());
        assertTrue(second.result().isCompletedExceptionally());
    }

    private static ReplicaInbox.Append request() {
        return new ReplicaInbox.Append(new byte[1], new CompletableFuture<LogEntry>(), null, -1);
    }
}
