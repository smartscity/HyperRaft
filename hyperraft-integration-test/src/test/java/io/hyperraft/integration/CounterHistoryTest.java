package io.hyperraft.integration;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

final class CounterHistoryTest {
    @Test
    void rejectsStaleIntermediateReadEvenWhenFinalStateMatches() {
        assertFalse(CounterHistory.linearizable(List.of(
                new CounterHistory.Operation(1, 2, true, 3, 3L),
                new CounterHistory.Operation(3, 4, false, 0, 0L),
                new CounterHistory.Operation(5, 6, false, 0, 3L))));
    }

    @Test
    void exploresOverlappingOrderInsteadOfSortingResponses() {
        assertTrue(CounterHistory.linearizable(List.of(
                new CounterHistory.Operation(1, 4, true, 2, 2L),
                new CounterHistory.Operation(2, 3, true, 3, 5L),
                new CounterHistory.Operation(5, 6, false, 0, 5L))));
    }

    @Test
    void unknownWriteMayApplyAfterTimeoutButCannotApplyTwice() {
        var unknown = new CounterHistory.Operation(1, 2, true, 7, null);
        var before = new CounterHistory.Operation(3, 4, false, 0, 0L);
        assertTrue(CounterHistory.linearizable(List.of(unknown, before,
                new CounterHistory.Operation(5, 6, false, 0, 7L))));
        assertTrue(CounterHistory.linearizable(List.of(unknown, before)));
        assertFalse(CounterHistory.linearizable(List.of(unknown, before,
                new CounterHistory.Operation(5, 6, false, 0, 14L))));
    }
}
