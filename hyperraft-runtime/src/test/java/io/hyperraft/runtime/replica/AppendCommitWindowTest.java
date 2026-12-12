package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Checks separation between owner eligibility and the storage worker's sample.
 */
class AppendCommitWindowTest {
    private final ReplicaWriteTimeline timeline = new ReplicaWriteTimeline("node", "group");

    @Test
    void acceptsOnlyMonotoneAlreadyQualifiedPrefixesAndSnapshotsOnce() {
        var prefix = new AppendCommitWindow(1, 5, timeline);
        prefix.offer(3);
        prefix.offer(2);
        prefix.offer(6);
        assertEquals(3, prefix.getAsLong());
        prefix.offer(5);
        prefix.durable();
        assertTrue(prefix.advanced());
        assertEquals(3, prefix.publishedIndex());
    }

    @Test
    void newerTermQualificationCannotBeClippedOntoOlderEntries() {
        var prefix = new AppendCommitWindow(1, 5, timeline);
        prefix.offer(6);
        assertEquals(1, prefix.getAsLong());
        prefix.offer(5);
        assertFalse(prefix.advanced());
    }
}
