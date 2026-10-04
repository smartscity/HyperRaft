package io.hyperraft.tools.concurrent.mailbox;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

class DisruptorMailboxTest {
    @Test
    void preservesExactCapacityBatchLimitAndSlotReuse() {
        try (BatchMailbox<Integer> mailbox = mailbox(3, 2)) {
            assertEquals(3, mailbox.specification().capacity());
            assertEquals(0, mailbox.pending());
            assertTrue(mailbox.tryPublish(1));
            assertTrue(mailbox.tryPublish(2));
            assertTrue(mailbox.tryPublish(3));
            assertFalse(mailbox.tryPublish(4));
            assertEquals(3, mailbox.pending());
            List<Integer> received = new ArrayList<>();
            assertEquals(2, mailbox.drain(received::add));
            assertEquals(1, mailbox.pending());
            assertTrue(mailbox.tryPublish(4));
            assertTrue(mailbox.tryPublish(5));
            assertFalse(mailbox.tryPublish(6));
            assertEquals(2, mailbox.drain(received::add));
            assertEquals(1, mailbox.drain(received::add));
            assertEquals(List.of(1, 2, 3, 4, 5), received);
            assertEquals(0, mailbox.drain(received::add));
            assertEquals(0, mailbox.pending());
        }
    }

    @Test
    void releasesConsumedSlotBeforeCallbackAndDoesNotReplayFailure() {
        try (BatchMailbox<Integer> mailbox = mailbox(1, 1)) {
            assertTrue(mailbox.tryPublish(1));
            assertThrows(
                    IllegalStateException.class,
                    () ->
                            mailbox.drain(
                                    value -> {
                                        assertEquals(1, value);
                                        assertTrue(mailbox.tryPublish(2));
                                        throw new IllegalStateException("callback failed");
                                    }));
            List<Integer> remaining = new ArrayList<>();
            assertEquals(1, mailbox.drain(remaining::add));
            assertEquals(List.of(2), remaining);
        }
    }

    @Test
    void closeRetainsAcceptedItemsAndRejectsFurtherPublication() {
        BatchMailbox<Integer> mailbox = mailbox(3, 2);
        assertTrue(mailbox.tryPublish(1));
        assertTrue(mailbox.tryPublish(2));
        mailbox.close();
        mailbox.close();
        assertFalse(mailbox.tryPublish(3));
        List<Integer> discarded = new ArrayList<>();
        assertEquals(2, mailbox.drain(discarded::add));
        assertEquals(List.of(1, 2), discarded);
        assertEquals(0, mailbox.drain(discarded::add));
    }

    @Test
    @Timeout(15)
    void multipleProducersWrapWithoutLossDuplicationOrPerProducerReordering() throws Exception {
        try (BatchMailbox<Integer> mailbox = mailbox(7, 3);
                var workers = Executors.newFixedThreadPool(4)) {
            CountDownLatch start = new CountDownLatch(1);
            List<java.util.concurrent.Future<?>> producers = new ArrayList<>();
            for (int producer = 0; producer < 4; producer++) {
                int id = producer;
                producers.add(
                        workers.submit(
                                () -> {
                                    start.await();
                                    for (int sequence = 0; sequence < 1000; sequence++) {
                                        while (!mailbox.tryPublish(id * 1000 + sequence)) {
                                            if (Thread.currentThread().isInterrupted()) {
                                                return null;
                                            }
                                            Thread.onSpinWait();
                                        }
                                    }
                                    return null;
                                }));
            }
            try {
                int[] next = new int[4];
                AtomicInteger received = new AtomicInteger();
                start.countDown();
                while (received.get() < 4000) {
                    if (Thread.currentThread().isInterrupted()) {
                        workers.shutdownNow();
                        fail("consumer interrupted");
                    }
                    mailbox.drain(
                            value -> {
                                int producer = value / 1000;
                                assertEquals(next[producer]++, value % 1000);
                                received.incrementAndGet();
                            });
                }
                for (var producer : producers) {
                    producer.get(5, TimeUnit.SECONDS);
                }
                assertArrayEquals(new int[] {1000, 1000, 1000, 1000}, next);
            } finally {
                workers.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(15)
    void concurrentCloseLeavesEveryAcceptedPublicationDrainable() throws Exception {
        BatchMailbox<Integer> mailbox = mailbox(1023, 64);
        Set<Integer> accepted = ConcurrentHashMap.newKeySet();
        AtomicInteger ids = new AtomicInteger();
        AtomicBoolean stop = new AtomicBoolean();
        CountDownLatch published = new CountDownLatch(4);
        try (var workers = Executors.newFixedThreadPool(4)) {
            List<java.util.concurrent.Future<?>> producers = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                producers.add(
                        workers.submit(
                                () -> {
                                    do {
                                        int value = ids.incrementAndGet();
                                        if (mailbox.tryPublish(value)) {
                                            accepted.add(value);
                                            published.countDown();
                                        }
                                    } while (!stop.get());
                                }));
            }
            try {
                assertTrue(published.await(5, TimeUnit.SECONDS));
                mailbox.close();
            } finally {
                stop.set(true);
            }
            for (var producer : producers) {
                producer.get(5, TimeUnit.SECONDS);
            }
        }
        Set<Integer> drained = new java.util.HashSet<>();
        while (mailbox.drain(value -> assertTrue(drained.add(value))) != 0) {}
        assertEquals(accepted, drained);
        assertFalse(mailbox.tryPublish(-1));
    }

    private static BatchMailbox<Integer> mailbox(int capacity, int batchSize) {
        return DisruptorMailboxFactory.INSTANCE.create(
                new MailboxSpec("test", capacity, batchSize));
    }
}
