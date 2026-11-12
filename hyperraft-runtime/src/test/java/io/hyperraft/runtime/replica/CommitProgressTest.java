package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Checks commit receipt identity independently of the storage execution scheduler.
 */
class CommitProgressTest {
    @Test
    void collectingOlderReceiptDoesNotReleaseNewerInFlightCommit() {
        var progress = new CommitProgress();
        var first = ticket();
        progress.admit(first);
        assertFalse(progress.canSubmit());
        first.completion.complete(null);
        assertTrue(progress.canSubmit());
        var second = ticket();
        progress.admit(second);
        progress.collect(first);
        assertFalse(progress.canSubmit());
        assertThrows(IllegalStateException.class, () -> progress.collect(second));
        second.completion.complete(null);
        progress.collect(second);
        assertTrue(progress.canSubmit());
    }

    @Test
    void rejectsOutOfOrderCollectionAndRollsBackOnlyLatestAdmission() {
        var progress = new CommitProgress();
        var first = ticket();
        progress.admit(first);
        first.completion.complete(null);
        var second = ticket();
        progress.admit(second);
        second.completion.complete(null);
        assertThrows(IllegalStateException.class, () -> progress.collect(second));
        assertThrows(IllegalStateException.class, () -> progress.rejectLatest(first));
        progress.rejectLatest(second);
        progress.collect(first);
        assertTrue(progress.canSubmit());
    }

    private static OrderedStorageQueue.Ticket ticket() {
        return new OrderedStorageQueue.Ticket(new StorageWrite.Action(() -> {}),
                OrderedStorageQueue.Kind.COMMIT, () -> {}, ignored -> {}, true, () -> {}, () -> {});
    }
}
