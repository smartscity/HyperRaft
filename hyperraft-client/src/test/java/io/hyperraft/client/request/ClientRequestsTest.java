package io.hyperraft.client.request;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

@Timeout(10)
final class ClientRequestsTest {
    @Test
    void shutdownDuringEncodingCannotPublishAnUntrackedRequest() throws Exception {
        var ids = new AtomicLong();
        var requests =
                new ClientRequests<TestExchange>(
                        1,
                        ids::incrementAndGet,
                        () -> new WriteFailure(WriteStatus.SERVER_STOPPED),
                        () -> new WriteFailure(WriteStatus.BACKPRESSURE));
        CountDownLatch encoding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var caller = Executors.newSingleThreadExecutor()) {
            var submission =
                    caller.submit(
                            () ->
                                    requests.submit(
                                            (id, finished) -> {
                                                encoding.countDown();
                                                try {
                                                    assertTrue(release.await(2, TimeUnit.SECONDS));
                                                } catch (InterruptedException failure) {
                                                    throw new AssertionError(failure);
                                                }
                                                return new TestExchange(id, finished);
                                            },
                                            exchange -> exchange));
            try {
                assertTrue(encoding.await(2, TimeUnit.SECONDS));
                requests.quiesce();
                requests.failAll();
            } finally {
                release.countDown();
            }
            var result = submission.get(2, TimeUnit.SECONDS);
            WriteFailure failure =
                    assertInstanceOf(
                            WriteFailure.class,
                            assertThrows(
                                            ExecutionException.class,
                                            () -> result.get(2, TimeUnit.SECONDS))
                                    .getCause());
            assertEquals(WriteStatus.SERVER_STOPPED, failure.status());
            assertEquals(0, requests.size());
        }
    }

    private static final class TestExchange extends ClientExchange<Void> {
        private TestExchange(long id, Runnable release) {
            super(id, Long.MAX_VALUE, release);
        }

        @Override
        void start() {
            org.junit.jupiter.api.Assertions.fail("request was admitted after shutdown");
        }

        @Override
        void timedOut() {
            fail(new WriteFailure(WriteStatus.UNKNOWN_OUTCOME));
        }

        @Override
        void transportFailed() {
            fail(new WriteFailure(WriteStatus.SERVER_STOPPED));
        }
    }
}
