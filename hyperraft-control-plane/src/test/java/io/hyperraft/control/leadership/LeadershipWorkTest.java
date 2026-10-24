package io.hyperraft.control.leadership;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.security.AuthorizationPolicy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LeadershipWorkTest {
    @Test
    void closeJoinsTheEntireDelegatedCallEvenBetweenItsInlineStages() throws Exception {
        try (var workers = new OperationCoordinator(new AuthorizationPolicy(), ignored -> {}, 1, 1, 8)) {
            var work = new LeadershipWork(workers);
            var entered = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var caller = CompletableFuture.supplyAsync(() -> work.withinCaller(() -> {
                entered.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new AssertionError(failure);
                }
                return "finished publication";
            }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            work.stopAdmission();
            var closed = CompletableFuture.runAsync(work::close);
            assertFalse(closed.isDone());
            assertThrows(TransferControlFailure.class, () -> work.withinCaller(() -> fail("late caller")));
            release.countDown();
            assertEquals("finished publication", caller.get(5, TimeUnit.SECONDS));
            closed.get(5, TimeUnit.SECONDS);
            assertTrue(work.closed());
        }
    }
}
