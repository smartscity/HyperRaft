package io.hyperraft.runtime.replica;

import io.hyperraft.runtime.config.AppendSettings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks real mailbox admission, monotonic sealing, byte bounds and shutdown.
 */
class AppendMailboxTest {
    @Test
    void partialStorageCreditsDrainWithoutRequiringAFullMaximumBatch() {
        var mailbox = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
        var first = request(1, 1);
        var second = request(2, 32768);
        var third = request(3, 1);
        mailbox.offer(first);
        mailbox.offer(second);
        mailbox.offer(third);
        assertEquals(java.util.List.of(first), mailbox.drain(new AppendCapacity(1, 34)));
        assertTrue(mailbox.drain(new AppendCapacity(2, 100)).isEmpty());
        assertEquals(java.util.List.of(second), mailbox.drain(new AppendCapacity(2, 32801)));
        assertEquals(java.util.List.of(third), mailbox.drain(new AppendCapacity(1, 34)));
    }

    @Test
    void backlogFormsOrderedBoundedBatchesWithoutEmptyFlushes() {
        AppendMailbox mailbox = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
        var requests = new ArrayList<ReplicaInbox.Append>();
        for (int i = 0; i < 70; i++) {
            var request = request(i, 32);
            requests.add(request);
            assertTrue(mailbox.offer(request));
        }
        assertEquals(requests.subList(0, 32), mailbox.drain());
        assertEquals(requests.subList(32, 64), mailbox.drain());
        assertEquals(requests.subList(64, 70), mailbox.drain());
        assertTrue(mailbox.drain().isEmpty());
    }

    @Test
    void deadlineStartsAtAdmissionAndFullBatchDoesNotWait() {
        AtomicLong clock = new AtomicLong(1000);
        AppendMailbox mailbox = new AppendMailbox(new AppendSettings(4, 65536, 2,
                49152, Duration.ofNanos(100)), clock::get);
        var first = request(1, 1);
        assertTrue(mailbox.offer(first));
        clock.addAndGet(99);
        assertTrue(mailbox.drain().isEmpty());
        clock.incrementAndGet();
        assertEquals(java.util.List.of(first), mailbox.drain());
        assertTrue(mailbox.offer(request(2, 1)));
        assertTrue(mailbox.offer(request(3, 1)));
        assertEquals(2, mailbox.drain().size());
    }

    @Test
    void byteSplitPreservesLookAheadAndCredits() {
        AppendMailbox mailbox = new AppendMailbox(new AppendSettings(4, 65602, 32,
                49152, Duration.ZERO), System::nanoTime);
        var first = request(1, 32768);
        var second = request(2, 32768);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.offer(second));
        assertFalse(mailbox.offer(request(3, 1)));
        assertEquals(java.util.List.of(first), mailbox.drain());
        assertTrue(mailbox.offer(request(3, 1)));
        var rest = mailbox.drain();
        assertEquals(2, rest.size());
        assertSame(second, rest.getFirst());
    }

    @Test
    void shutdownRejectsStagedRingAndLookAheadAndReleasesCapacity() {
        AtomicLong clock = new AtomicLong();
        AppendMailbox mailbox = new AppendMailbox(new AppendSettings(3, 100000, 32,
                49152, Duration.ofMillis(1)), clock::get);
        var first = request(1, 1);
        mailbox.offer(first);
        assertTrue(mailbox.drain().isEmpty());
        var second = request(2, 1);
        mailbox.offer(second);
        var rejected = new ArrayList<ReplicaInbox.Append>();
        mailbox.discard(rejected::add);
        assertEquals(java.util.List.of(first, second), rejected);
        assertTrue(mailbox.drain().isEmpty());
        assertTrue(mailbox.offer(request(3, 1)));
    }

    private static ReplicaInbox.Append request(int id, int bytes) {
        byte[] payload = new byte[bytes];
        payload[0] = (byte) id;
        return new ReplicaInbox.Append(payload, new CompletableFuture<>(), null);
    }
}
