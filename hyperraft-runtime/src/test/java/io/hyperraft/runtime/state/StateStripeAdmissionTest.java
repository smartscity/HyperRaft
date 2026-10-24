package io.hyperraft.runtime.state;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import io.hyperraft.observability.metric.StateObservation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
final class StateStripeAdmissionTest {
    @Test
    void auxiliarySaturationPreservesApplyAndQueryReservations(@TempDir Path root) throws Exception {
        var groupId = new GroupId("group");
        var log = new FileLogStorage(root, new NodeId("node"), groupId);
        log.append(new LogEntry(1, 1, new byte[] {1}));
        log.commit(1);
        AtomicInteger applied = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try (var registry = new PrometheusObservationRegistry("cluster", "node", false);
             var worker = Executors.newSingleThreadExecutor()) {
            StateStripe stripe = new StateStripe(0, 1, 1, 1, failure::set,
                    StateObservation.bind(registry));
            ApplyGroup group = new ApplyGroup(groupId, log, entry -> applied.incrementAndGet(), 0);
            CommittedApply apply = new CommittedApply(group, stripe, 1);
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            try {
                stripe.start(worker);
                assertTrue(stripe.offer(new StateWork() {
                    @Override
                    public void execute() {
                        entered.countDown();
                        try {
                            assertTrue(release.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            throw new AssertionError(interrupted);
                        }
                    }

                    @Override
                    public void discard() {
                        fail("accepted blocker was discarded");
                    }
                }));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                StateWork auxiliary = new StateWork() {
                    @Override
                    public void execute() {
                    }

                    @Override
                    public void discard() {
                    }
                };
                assertTrue(stripe.offer(auxiliary));
                assertTrue(stripe.offer(auxiliary));
                assertFalse(stripe.offer(auxiliary));
                assertDoesNotThrow(apply::request);
                var query = assertDoesNotThrow(() -> apply.query(applied::get, Long.MAX_VALUE));
                release.countDown();
                assertEquals(1, query.get(5, TimeUnit.SECONDS));
                assertEquals(1, group.view(false).appliedIndex());
                assertNull(failure.get());
                assertTrue(stripe.running());
                assertTrue(registry.scrape().contains(
                        "hyperraft_state_queue_wait_seconds_count{cluster_id=\"cluster\",node_id=\"node\"} 5"));
            } finally {
                release.countDown();
                stripe.quiesce();
                stripe.awaitStopped();
            }
        }
    }
}
