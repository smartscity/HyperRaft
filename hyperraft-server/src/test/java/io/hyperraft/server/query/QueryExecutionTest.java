package io.hyperraft.server.query;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.transport.rpc.QueryStatus;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
final class QueryExecutionTest {
    @Test
    void cancelledQueuedQueryNeverEntersBusinessCallback() {
        QueryExecution execution = new QueryExecution();
        execution.cancel();
        QueryExecutionFailure failure = assertThrows(QueryExecutionFailure.class,
                () -> execution.run(() -> fail("cancelled callback ran")));
        assertEquals(QueryStatus.TIMEOUT, failure.status());
        assertFalse(execution.running());
    }

    @Test
    void cancellationRetainsExecutionLeaseUntilCallbackActuallyReturns() throws Exception {
        QueryExecution execution = new QueryExecution();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var callback = pool.submit(() -> execution.run(() -> {
                entered.countDown();
                while (release.getCount() > 0) {
                    try {
                        release.await();
                    } catch (InterruptedException ignored) {
                        interrupted.countDown();
                    }
                }
                return new byte[0];
            }));
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                execution.cancel();
                assertTrue(interrupted.await(2, TimeUnit.SECONDS));
                assertTrue(execution.running());
                assertEquals("INTERRUPT_REQUESTED", execution.stage());
                assertFalse(callback.isDone());
            } finally {
                release.countDown();
            }
            callback.get(2, TimeUnit.SECONDS);
            assertFalse(execution.running());
            assertFalse(pool.submit(() -> Thread.currentThread().isInterrupted())
                    .get(2, TimeUnit.SECONDS));
        }
    }

    @Test
    void cancellationBeforeEncodingPreventsAResultFromEscaping() {
        QueryExecution execution = new QueryExecution();
        QueryExecutionFailure failure = assertThrows(QueryExecutionFailure.class,
                () -> execution.run(() -> {
                    execution.cancel();
                    execution.encoding();
                    return new byte[] {1};
                }));
        assertEquals(QueryStatus.TIMEOUT, failure.status());
        assertFalse(Thread.currentThread().isInterrupted());
        assertFalse(execution.running());
    }
}
