package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class AeronPeerWakeupTest {
    @Test
    void notificationBeforeBindingSurvivesUntilTheFirstIdleWait() throws Exception {
        var wakeup = new AeronPeerWakeup();
        wakeup.signal();
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> {
                wakeup.bind();
                try {
                    wakeup.await(TimeUnit.SECONDS.toNanos(5));
                } finally {
                    wakeup.clear();
                }
            }).get(1, TimeUnit.SECONDS);
        }
    }

    @Test
    void notificationAfterBindingAndImmediatelyBeforeParkIsNotLost() throws Exception {
        var wakeup = new AeronPeerWakeup();
        var bound = new CountDownLatch(1);
        var park = new CountDownLatch(1);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var finished = worker.submit(() -> {
                wakeup.bind();
                bound.countDown();
                try {
                    assertTrue(park.await(3, TimeUnit.SECONDS));
                    wakeup.await(TimeUnit.SECONDS.toNanos(5));
                } finally {
                    wakeup.clear();
                }
                return null;
            });
            assertTrue(bound.await(3, TimeUnit.SECONDS));
            wakeup.signal();
            park.countDown();
            finished.get(1, TimeUnit.SECONDS);
        } finally {
            park.countDown();
        }
    }
}
