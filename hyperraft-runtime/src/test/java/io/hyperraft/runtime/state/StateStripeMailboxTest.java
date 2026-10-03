package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class StateStripeMailboxTest {
    @Test
    @Timeout(10)
    void shutdownFinishesCurrentCallbackAndDiscardsAcceptedRemainder() throws Exception {
        StateStripe stripe = new StateStripe(0, 1, 1, failure -> {});
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        AtomicInteger discarded = new AtomicInteger();
        AtomicReference<Throwable> interrupted = new AtomicReference<>();
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                stripe.start(worker);
                assertTrue(
                        stripe.offer(
                                new StateWork() {
                                    @Override
                                    public void execute() {
                                        entered.countDown();
                                        try {
                                            release.await();
                                            completed.incrementAndGet();
                                        } catch (InterruptedException failure) {
                                            interrupted.set(failure);
                                        }
                                    }

                                    @Override
                                    public void discard() {
                                        discarded.incrementAndGet();
                                    }
                                }));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertTrue(stripe.offer(counted(completed, discarded)));
                assertTrue(stripe.offer(counted(completed, discarded)));
                assertFalse(stripe.offer(counted(completed, discarded)));
                stripe.quiesce();
                assertFalse(stripe.offer(counted(completed, discarded)));
            } finally {
                release.countDown();
                stripe.quiesce();
                stripe.awaitStopped();
            }
        }
        assertEquals(1, completed.get());
        assertEquals(2, discarded.get());
        assertNull(interrupted.get());
    }

    @Test
    @Timeout(10)
    void callbackFailureConsumesFailingWorkAndDiscardsLaterWork() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        StateStripe stripe = new StateStripe(0, 1, 1, failure::set);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        AtomicInteger discarded = new AtomicInteger();
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                stripe.start(worker);
                assertTrue(
                        stripe.offer(
                                new StateWork() {
                                    @Override
                                    public void execute() {
                                        entered.countDown();
                                        try {
                                            release.await();
                                        } catch (InterruptedException interrupted) {
                                            Thread.currentThread().interrupt();
                                        }
                                        throw new IllegalStateException("callback failure");
                                    }

                                    @Override
                                    public void discard() {
                                        discarded.incrementAndGet();
                                    }
                                }));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertTrue(stripe.offer(counted(completed, discarded)));
            } finally {
                release.countDown();
                stripe.quiesce();
            }
            stripe.awaitStopped();
        }
        assertFalse(stripe.running());
        assertEquals("callback failure", failure.get().getMessage());
        assertEquals(0, completed.get());
        assertEquals(1, discarded.get());
    }

    @Test
    @Timeout(10)
    void interruptBetweenBatchItemsDoesNotRunTheNextCallback() throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        StateStripe stripe = new StateStripe(0, 1, 1, failure::set);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        AtomicInteger discarded = new AtomicInteger();
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                stripe.start(worker);
                assertTrue(
                        stripe.offer(
                                new StateWork() {
                                    @Override
                                    public void execute() {
                                        entered.countDown();
                                        try {
                                            release.await();
                                        } catch (InterruptedException ignored) {
                                            // The callback deliberately leaves the worker
                                            // interrupted.
                                        }
                                        Thread.currentThread().interrupt();
                                    }

                                    @Override
                                    public void discard() {
                                        discarded.incrementAndGet();
                                    }
                                }));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                assertTrue(stripe.offer(counted(completed, discarded)));
                release.countDown();
                stripe.awaitStopped();
            } finally {
                release.countDown();
                stripe.quiesce();
            }
        }
        assertInstanceOf(InterruptedException.class, failure.get());
        assertEquals(0, completed.get());
        assertEquals(1, discarded.get());
    }

    private static StateWork counted(AtomicInteger completed, AtomicInteger discarded) {
        return new StateWork() {
            @Override
            public void execute() {
                completed.incrementAndGet();
            }

            @Override
            public void discard() {
                discarded.incrementAndGet();
            }
        };
    }
}
