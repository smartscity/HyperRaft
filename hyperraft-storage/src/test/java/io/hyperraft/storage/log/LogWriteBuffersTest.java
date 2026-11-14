package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.storage.file.StorageIoFailure;
import java.nio.ByteOrder;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(15)
class LogWriteBuffersTest {
    @Test
    void boundedSlotsWaitAndReturnWithoutFallbackAllocation() throws Exception {
        try (var pool = new LogWriteBuffers(4); var worker = Executors.newSingleThreadExecutor()) {
            var held = new ArrayList<LogWriteBuffers.Lease>();
            for (int i = 0; i < 4; i++) {
                held.add(pool.acquire());
            }
            var original = held.getFirst().buffer();
            original.order(ByteOrder.LITTLE_ENDIAN).position(17);
            var waiting = worker.submit(pool::acquire);
            awaitOutstanding(pool, 5);
            assertFalse(waiting.isDone());
            assertThrows(IllegalStateException.class, pool::close);
            held.removeFirst().close();
            try (var acquired = waiting.get(3, TimeUnit.SECONDS)) {
                assertSame(original, acquired.buffer());
                assertEquals(0, acquired.buffer().position());
                assertEquals(LogWriteBuffers.BUFFER_BYTES, acquired.buffer().remaining());
                assertEquals(ByteOrder.BIG_ENDIAN, acquired.buffer().order());
            }
            held.forEach(LogWriteBuffers.Lease::close);
            assertEquals(0, pool.outstandingAcquisitions());
        }
    }

    @Test
    void closeCannotWinBetweenLastReturnAndWaitingAcquire() throws Exception {
        try (var pool = new LogWriteBuffers(1); var worker = Executors.newSingleThreadExecutor()) {
            var held = pool.acquire();
            var waiting = worker.submit(pool::acquire);
            awaitOutstanding(pool, 2);
            synchronized (pool) {
                held.close();
                assertEquals(1, pool.outstandingAcquisitions(), "the waiter still owns an obligation");
                assertThrows(IllegalStateException.class, pool::close);
            }
            try (var acquired = waiting.get(3, TimeUnit.SECONDS)) {
                assertNotNull(acquired.buffer(), "early close must not poison the accepted waiter");
            }
            pool.close();
            pool.close();
            assertThrows(IllegalStateException.class, pool::acquire);
        }
    }

    @Test
    void interruptedWaiterFailsExplicitlyAndReturnsItsOutstandingCredit() throws Exception {
        try (var pool = new LogWriteBuffers(1); var worker = Executors.newSingleThreadExecutor();
                var held = pool.acquire()) {
            var thread = new AtomicReference<Thread>();
            var waiting = worker.submit(() -> {
                thread.set(Thread.currentThread());
                assertThrows(StorageIoFailure.class, pool::acquire);
                return Thread.currentThread().isInterrupted();
            });
            awaitOutstanding(pool, 2);
            thread.get().interrupt();
            assertTrue(waiting.get(3, TimeUnit.SECONDS));
            assertEquals(1, pool.outstandingAcquisitions());
        }
    }

    @Test
    void aLeaseCanReturnOnlyOnceAndClosedViewsCannotBeRetrieved() {
        try (var pool = new LogWriteBuffers(1)) {
            var lease = pool.acquire();
            lease.close();
            lease.close();
            assertEquals(0, pool.outstandingAcquisitions());
            assertThrows(IllegalStateException.class, lease::buffer);
            try (var reused = pool.acquire()) {
                assertEquals(1, pool.outstandingAcquisitions());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new LogWriteBuffers(0));
        assertThrows(IllegalArgumentException.class, () -> new LogWriteBuffers(5));
    }

    private static void awaitOutstanding(LogWriteBuffers pool, int expected) {
        long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (pool.outstandingAcquisitions() != expected && System.nanoTime() < deadline) {
            LockSupport.parkNanos(100_000);
        }
        assertEquals(expected, pool.outstandingAcquisitions());
    }
}
