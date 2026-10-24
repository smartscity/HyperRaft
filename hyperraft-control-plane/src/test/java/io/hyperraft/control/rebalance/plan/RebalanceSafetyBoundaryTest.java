package io.hyperraft.control.rebalance.plan;

import static io.hyperraft.control.rebalance.plan.RebalancePlanFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.core.identity.ClusterId;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RebalanceSafetyBoundaryTest {
    @TempDir Path directory;

    @Test
    void cancellationPublicationJoinsAnEnteredSendAndBlocksEveryLaterSend() throws Exception {
        var task = new RebalanceTask(UUID.randomUUID(), UUID.randomUUID(),
                new RebalanceReadBudget(Duration.ofSeconds(10), Duration.ofSeconds(10), 20));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var published = new AtomicBoolean();
        var sending = CompletableFuture.supplyAsync(() -> task.send(() -> {
            entered.countDown();
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException failure) {
                throw new AssertionError(failure);
            }
            assertFalse(published.get());
            return "sent";
        }));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        var cancelling = CompletableFuture.supplyAsync(() -> task.cancel(() -> {
            published.set(true);
            return "cancelled";
        }));
        release.countDown();
        assertEquals("sent", sending.get(5, TimeUnit.SECONDS));
        assertEquals("cancelled", cancelling.get(5, TimeUnit.SECONDS));
        var failure = assertThrows(RebalancePlanFailure.class, () -> task.send(() -> fail("send after cancellation")));
        assertEquals(RebalancePlanFailure.Reason.CANCELLED, failure.reason());
        var other = new RebalanceTask(UUID.randomUUID(), UUID.randomUUID(),
                new RebalanceReadBudget(Duration.ofSeconds(10), Duration.ofSeconds(10), 20));
        assertThrows(IllegalStateException.class, () -> other.cancel(() -> { throw new IllegalStateException("not published"); }));
        assertEquals("permitted", other.send(() -> "permitted"));
        other.stop();
        assertThrows(RebalancePlanFailure.class, () -> other.send(() -> fail("send after shutdown")));
    }

    @Test
    void retainsMoreThan32ReceiptsAndReservesCapacityForSafeClosure() {
        long now = 1_000;
        var store = new RebalancePlanStore(directory, new ClusterId("c1"), UUID.randomUUID(), true,
                new GovernanceReservations(), now);
        var plan = store.create(plan(now), hash("preview"), hash("request"), now);
        var original = store.admit(plan.planId(), RebalancePlanCodec.digest(plan), 1, "admin", hash("execute"), now);
        var receipts = new ArrayList<RebalanceAttempt>();
        for (int i = 1; i <= RebalanceAttemptHistory.LIMIT; i++) {
            receipts.add(new RebalanceAttempt(UUID.randomUUID(), i, RebalanceAttempt.Mode.CHECK,
                    hash("check-" + i), "admin", i, now, now + 100, 1, true));
        }
        var operation = original.toBuilder().previousAttempts(receipts)
                .attempt(new RebalanceAttempt(UUID.randomUUID(), 1025, RebalanceAttempt.Mode.CHECK,
                        hash("current"), "admin", 1025, now, now + 100, 1, true)).build();
        assertEquals(RebalancePlanFailure.Reason.PLAN_STORE_FULL,
                assertThrows(RebalancePlanFailure.class,
                        () -> RebalanceAttemptHistory.next(operation, RebalanceAttempt.Mode.CHECK, now + 2)).reason());
        var closure = RebalanceAttemptHistory.next(operation, RebalanceAttempt.Mode.CLOSE, now + 2);
        assertEquals(1025, closure.size());
        assertEquals(receipts.getFirst(), closure.getFirst());
        assertEquals(receipts.get(32), closure.get(32));
        var expired = RebalanceAttemptHistory.next(operation, RebalanceAttempt.Mode.CHECK,
                now + Duration.ofDays(7).toMillis() + 2);
        assertEquals(java.util.List.of(operation.attempt()), expired);
    }
}
