package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Specifies bounded-turn progress coalescing without changing callback ownership.
 */
class LeaderProgressBatchTest {
    @Test
    void repeatedIntentionsFlushOnceBeforeFreshAppendAndRemainCollecting() {
        var batch = new LeaderProgressBatch();
        var calls = new ArrayList<String>();
        batch.begin();
        for (int count = 0; count < 20; count++) {
            assertTrue(batch.deferCommit());
            assertTrue(batch.deferReplication());
        }
        batch.flush(() -> calls.add("commit"), () -> calls.add("send"));
        assertEquals(List.of("commit", "send"), calls);
        assertTrue(batch.deferReplication());
        batch.finish(() -> calls.add("commit"), () -> calls.add("send"));
        assertEquals(List.of("commit", "send", "send"), calls);
        assertFalse(batch.deferCommit());
    }

    @Test
    void cancellationAndFailedFlushCannotRetainSchedulingIntentions() {
        var batch = new LeaderProgressBatch();
        batch.begin();
        batch.deferCommit();
        batch.cancel();
        batch.finish(() -> fail("cancelled commit"), () -> fail("cancelled send"));
        batch.begin();
        batch.deferCommit();
        batch.deferReplication();
        assertThrows(IllegalStateException.class, () -> batch.finish(() -> {
            throw new IllegalStateException("storage rejection");
        }, () -> fail("send after failure")));
        assertFalse(batch.deferCommit());
        assertFalse(batch.deferReplication());
    }
}
