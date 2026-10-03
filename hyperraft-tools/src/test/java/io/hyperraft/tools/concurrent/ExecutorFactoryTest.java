package io.hyperraft.tools.concurrent;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

class ExecutorFactoryTest {
    @Test
    void admissionIsBoundedAndCloseDrainsAcceptedTasks() throws Exception {
        ManagedExecutor lane =
                BoundedExecutorFactory.INSTANCE.create(
                        new ExecutorSpec("factory-test", 1, 1, ShutdownPolicy.DRAIN));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<String> queued = new CompletableFuture<>();
        try {
            lane.executor()
                    .execute(
                            () -> {
                                entered.countDown();
                                try {
                                    release.await();
                                } catch (InterruptedException failure) {
                                    Thread.currentThread().interrupt();
                                }
                            });
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            lane.executor().execute(() -> queued.complete(Thread.currentThread().getName()));
            assertThrows(RejectedExecutionException.class, () -> lane.executor().execute(() -> {}));
        } finally {
            release.countDown();
            lane.close();
        }
        assertEquals("factory-test-1", queued.get(2, TimeUnit.SECONDS));
        assertTrue(lane.executor().isTerminated());
        assertThrows(RejectedExecutionException.class, () -> lane.executor().execute(() -> {}));
    }

    @Test
    void workerCanCloseItsOwnLaneWithoutSelfWait() throws Exception {
        ManagedExecutor lane =
                BoundedExecutorFactory.INSTANCE.create(
                        new ExecutorSpec("self-close", 1, 1, ShutdownPolicy.DRAIN));
        CompletableFuture<Void> closed = new CompletableFuture<>();
        lane.executor()
                .execute(
                        () -> {
                            lane.close();
                            closed.complete(null);
                        });
        closed.get(2, TimeUnit.SECONDS);
        assertTrue(lane.executor().awaitTermination(2, TimeUnit.SECONDS));
    }

    @Test
    void invalidBoundsFailBeforeCreatingResources() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExecutorSpec("invalid", 0, 1, ShutdownPolicy.DRAIN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExecutorSpec("invalid", 1, 0, ShutdownPolicy.DRAIN));
    }
}
