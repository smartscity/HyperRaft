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

    @Test
    void lookaheadPreservesDeadlineAndChargesUntilTransferOrStop() {
        AtomicLong clock = new AtomicLong();
        var mailbox = new AppendMailbox(new AppendSettings(3, 65602, 3, 49152,
                Duration.ofNanos(10)), clock::get);
        var first = request(1, 1);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.drainFull(-1).isEmpty());
        clock.set(10);
        assertTrue(mailbox.drainFull(-1).isEmpty());
        assertEquals(java.util.List.of(first), mailbox.drain());
        var second = request(2, 32768);
        var third = request(3, 32768);
        assertTrue(mailbox.offer(second));
        assertTrue(mailbox.drainFull(-1).isEmpty());
        assertTrue(mailbox.offer(third));
        assertFalse(mailbox.offer(request(4, 1)));
        assertEquals(java.util.List.of(second), mailbox.drainFull(-1));
        assertTrue(mailbox.drainFull(-1).isEmpty());
        var rejected = new ArrayList<ReplicaInbox.Append>();
        mailbox.discard(rejected::add);
        assertEquals(java.util.List.of(third), rejected);
        assertTrue(mailbox.drainFull(-1).isEmpty());
    }

    @Test
    void commitCarrierNeedsEnoughWorkAndTheOriginalDeadlineAndTerm() {
        var clock = new AtomicLong(1000);
        var observed = new ArrayList<Long>();
        var mailbox = new AppendMailbox(new AppendSettings(8, 65536, 4, 49152, Duration.ofNanos(10)),
                clock::get, observed::add);
        var first = request(1, 8);
        var second = request(2, 8);
        var pinned = new ReplicaInbox.Append(new byte[8], new CompletableFuture<>(), null, 3);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.offer(second));
        clock.addAndGet(9);
        assertTrue(mailbox.offer(pinned));
        assertTrue(mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 3).isEmpty());
        clock.incrementAndGet();
        assertTrue(mailbox.drainFull(3).isEmpty());
        assertTrue(mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 2).isEmpty());
        assertTrue(observed.isEmpty());
        assertEquals(java.util.List.of(first, second, pinned), mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 3));
        assertEquals(java.util.List.of(10L, 10L, 1L), observed);
        assertTrue(mailbox.isEmpty());
    }

    @Test
    void carrierAllowsBytePressureAndLeavesSmallTailsForOrdinaryDrain() {
        var mailbox = new AppendMailbox(AppendSettings.defaults(), System::nanoTime);
        var first = request(1, 20_000);
        var second = request(2, 17_000);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 1).isEmpty());
        assertTrue(mailbox.offer(second));
        assertTrue(mailbox.drainFull(1).isEmpty());
        assertEquals(java.util.List.of(first, second), mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 1));
        var small = request(3, 1);
        assertTrue(mailbox.offer(small));
        assertTrue(mailbox.drain(AppendMailbox.Seal.COMMIT_CARRIER, 1).isEmpty());
        assertEquals(java.util.List.of(small), mailbox.drain());
    }

    private static ReplicaInbox.Append request(int id, int bytes) {
        byte[] payload = new byte[bytes];
        payload[0] = (byte) id;
        return new ReplicaInbox.Append(payload, new CompletableFuture<>(), null);
    }

    @Test
    void partialInspectionRetainsTheOriginalDeadlineAndPressureSeals() {
        var clock = new AtomicLong(100);
        var mailbox = new AppendMailbox(new AppendSettings(3, 100000, 32,
                49152, Duration.ofNanos(100)), clock::get);
        var first = request(1, 32);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.partialFor(3));
        clock.addAndGet(99);
        assertTrue(mailbox.drainFull(3).isEmpty());
        assertTrue(mailbox.partialFor(3));
        assertTrue(mailbox.drain().isEmpty());
        clock.incrementAndGet();
        assertEquals(java.util.List.of(first), mailbox.drain());
        assertTrue(mailbox.offer(request(2, 32768)));
        assertTrue(mailbox.partialFor(3));
        assertTrue(mailbox.offer(request(3, 32768)));
        assertFalse(mailbox.partialFor(3));
        assertEquals(1, mailbox.drainFull(3).size());
        assertTrue(mailbox.partialFor(3));
        assertTrue(mailbox.offer(request(4, 1)));
        assertTrue(mailbox.offer(request(5, 1)));
        assertFalse(mailbox.partialFor(3));
        assertEquals(3, mailbox.drainFull(3).size());
    }

    @Test
    void forecastRetainsOriginalTimestampsAndNeverExtractsPartialWork() {
        var clock = new AtomicLong(100);
        var mailbox = new AppendMailbox(AppendSettings.defaults(), clock::get);
        var first = request(1, 1);
        var second = request(2, 1);
        assertTrue(mailbox.offer(first));
        assertTrue(mailbox.partialFor(3));
        assertEquals(PriorApplyTurn.Demand.PARTIAL, mailbox.arrivals());
        clock.set(110);
        assertTrue(mailbox.offer(second));
        assertTrue(mailbox.partialFor(3));
        clock.set(500);
        assertEquals(new PriorApplyTurn.ArrivalSpan(100, 410), mailbox.arrivals());
        assertTrue(mailbox.drainFull(3).isEmpty());
        assertEquals(java.util.List.of(first, second), mailbox.drain());
    }
}
