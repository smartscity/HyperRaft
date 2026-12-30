package io.hyperraft.runtime.replica;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CW19 and CW20 exercise the actual managed writer with a blocked group.
 */
@Timeout(12)
class PublicationLaneTest {
    private static StorageExecution write(Runnable command) {
        return new StorageExecution(command, new CompletableFuture<>(), new StorageCompletionSignal());
    }

    @Test
    void idleHandoffCannotLoseACompletionOrLeakAClaimAfterLaunchFailure() throws Exception {
        var handoff = new PublicationHandoff();
        var count = new AtomicInteger();
        assertThrows(RejectedExecutionException.class, () -> handoff.offer(write(count::incrementAndGet),
                command -> { throw new RejectedExecutionException(); }));
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                for (int i = 1; i <= 512; i++) {
                    var next = write(count::incrementAndGet);
                    assertTrue(handoff.offer(next, worker));
                    next.outcome().get(2, TimeUnit.SECONDS);
                    assertEquals(i, count.get());
                }
            } finally {
                handoff.seal();
            }
        }
        assertThrows(RejectedExecutionException.class,
                () -> handoff.offer(write(count::incrementAndGet), Runnable::run));
    }

    @Test
    void idleWakeupsCannotConsumeTheNextCommandOrInterruptItsIo() throws Exception {
        var handoff = new PublicationHandoff();
        try (var worker = Executors.newSingleThreadExecutor()) {
            try {
                var started = new CompletableFuture<Thread>();
                assertTrue(handoff.offer(write(() -> started.complete(Thread.currentThread())), worker));
                var consumer = started.get(2, TimeUnit.SECONDS);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
                while (LockSupport.getBlocker(consumer) != handoff && System.nanoTime() < deadline) {
                    Thread.sleep(1);
                }
                assertSame(handoff, LockSupport.getBlocker(consumer));
                consumer.interrupt();
                LockSupport.unpark(consumer);
                var count = new AtomicInteger();
                var accepted = write(() -> {
                    assertFalse(Thread.currentThread().isInterrupted());
                    count.incrementAndGet();
                });
                assertTrue(handoff.offer(accepted, worker));
                handoff.seal();
                accepted.outcome().get(2, TimeUnit.SECONDS);
                assertEquals(1, count.get());
            } finally {
                handoff.seal();
            }
        }
    }

    @Test
    void sealBeforeConsumerStartsDrainsTheAcceptedCommandExactlyOnce() {
        var handoff = new PublicationHandoff();
        var consumer = new CompletableFuture<Runnable>();
        var count = new AtomicInteger();
        var work = write(count::incrementAndGet);
        assertTrue(handoff.offer(work, consumer::complete));
        handoff.seal();
        assertFalse(work.outcome().isDone());
        consumer.join().run();
        assertTrue(work.outcome().isDone());
        assertEquals(1, count.get());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void completionSeesAFreeClaimEvenOnFailure(boolean failIo) throws Exception {
        var start = new CompletableFuture<Thread>();
        var finish = new CompletableFuture<Thread>();
        var first = write(() -> {
            start.complete(Thread.currentThread());
            if (failIo) {
                throw new IllegalStateException("force failed");
            }
        });
        try (var lane = new PublicationLane()) {
            var routed = first.outcome().handle((ignored, failure) -> {
                assertEquals(failIo, failure != null);
                lane.execute(write(() -> finish.complete(Thread.currentThread())),
                        rejected -> fail("completion must observe the released I/O claim"));
                return null;
            });
            lane.execute(first, ignored -> fail());
            routed.get(2, TimeUnit.SECONDS);
            assertSame(start.join(), finish.get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void coldGroupBypassesBlockedForceAndRefusalDoesNotDuplicateWork() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var ran = new AtomicInteger();
        var cold = new CompletableFuture<Thread>();
        var owner = Thread.currentThread();
        try (var secondary = Executors.newSingleThreadExecutor(); var lane = new PublicationLane()) {
            try {
                lane.execute(write(() -> {
                    ran.incrementAndGet();
                    entered.countDown();
                    release.join();
                }), ignored -> fail());
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                lane.execute(write(() -> cold.complete(Thread.currentThread())), secondary);
                assertNotSame(owner, cold.get(2, TimeUnit.SECONDS));
                assertThrows(RejectedExecutionException.class, () ->
                        lane.execute(write(ran::incrementAndGet), command -> {
                            throw new RejectedExecutionException();
                        }));
                assertEquals(1, ran.get());
            } finally {
                release.complete(null);
            }
        }
        assertEquals(1, ran.get());
    }

    @Test
    void shutdownWaitsForRealCompletionAndSealsBothRoutes() throws Exception {
        var lane = new PublicationLane();
        var outcome = new CompletableFuture<Void>();
        var entered = new CountDownLatch(1);
        var release = new CompletableFuture<Void>();
        var closing = new CountDownLatch(1);
        var signal = new StorageCompletionSignal();
        try (var stopper = Executors.newSingleThreadExecutor()) {
            try {
                lane.execute(new StorageExecution(() -> {
                    entered.countDown();
                    release.join();
                }, outcome, signal), ignored -> fail());
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                var closed = stopper.submit(() -> {
                    closing.countDown();
                    lane.close();
                    assertTrue(outcome.isDone());
                });
                assertTrue(closing.await(2, TimeUnit.SECONDS));
                assertFalse(outcome.isDone());
                assertFalse(closed.isDone());
                release.complete(null);
                closed.get(2, TimeUnit.SECONDS);
                assertThrows(RejectedExecutionException.class,
                        () -> lane.execute(write(() -> fail()), ignored -> fail()));
            } finally {
                release.complete(null);
                lane.close();
            }
        }
    }

    @Test
    void adapterCancellationIsAWorkerFailureAndDoesNotCancelTheDrain() {
        var completion = new CompletableFuture<Void>();
        var failed = new java.util.concurrent.CancellationException();
        new StorageExecution(() -> {
            throw failed;
        }, completion, new StorageCompletionSignal()).run();
        assertFalse(completion.isCancelled());
        var error = assertThrows(java.util.concurrent.CompletionException.class, completion::join);
        assertSame(failed, error.getCause());
    }
}
