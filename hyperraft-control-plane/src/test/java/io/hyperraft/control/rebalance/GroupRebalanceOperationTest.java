package io.hyperraft.control.rebalance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Verifies terminal status publication before inline result notification.
 */
class GroupRebalanceOperationTest {
    private static final GroupId GROUP = new GroupId("publication");
    private static final Set<NodeId> VOTERS = Set.of(new NodeId("a"), new NodeId("b"), new NodeId("c"));
    private static final Set<NodeId> LEARNERS = Set.of(new NodeId("d"), new NodeId("e"));
    private static final GroupPlacementTarget TARGET = new GroupPlacementTarget(GROUP, VOTERS, LEARNERS);
    private static final RebalanceObservation ACTUAL = new RebalanceObservation(GROUP,
            new GroupMembership(new StableMembership(new GroupMembershipConfig(VOTERS, LEARNERS)), 0),
            new NodeId("a"), 0, false, Map.of());

    @Test
    void successPublishesStatusBeforeInlineCallbackOutsideMonitor() {
        var operation = new GroupRebalanceOperation(TARGET);
        var callback = operation.result().thenRun(() -> {
            assertFalse(Thread.holdsLock(operation));
            assertEquals(RebalanceStatus.Phase.COMPLETED, operation.status().phase());
            assertSame(ACTUAL, operation.status().actual());
        });
        operation.complete(ACTUAL);
        callback.join();
        assertTerminalAbsorbsLateUpdates(operation);
    }

    @Test
    void typedFailurePublishesStatusBeforeInlineCallbackOutsideMonitor() {
        var operation = new GroupRebalanceOperation(TARGET);
        var failure = new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED);
        var callback = operation.result().handle((value, problem) -> {
            assertFalse(Thread.holdsLock(operation));
            assertSame(failure, problem);
            assertEquals(RebalanceStatus.Phase.BLOCKED, operation.status().phase());
            assertEquals(failure.reason(), operation.status().lastError());
            return null;
        });
        operation.fail(failure);
        callback.join();
        assertTerminalAbsorbsLateUpdates(operation);
    }

    @Test
    void unexpectedFailurePublishesStatusBeforeInlineCallbackOutsideMonitor() {
        var operation = new GroupRebalanceOperation(TARGET);
        var failure = new IllegalStateException("unexpected");
        var callback = operation.result().handle((value, problem) -> {
            assertFalse(Thread.holdsLock(operation));
            assertSame(failure, problem);
            assertEquals(RebalanceStatus.Phase.FAILED, operation.status().phase());
            assertEquals(RebalanceFailure.Reason.INTERNAL_FAILURE, operation.status().lastError());
            return null;
        });
        operation.failUnexpected(failure);
        callback.join();
        assertTerminalAbsorbsLateUpdates(operation);
    }

    @Test
    void completionAndShutdownChooseOneConsistentTerminalOutcome() throws Exception {
        try (var workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "rebalance-publication-test", 2, 2, ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT))) {
            for (int index = 0; index < 32; index++) {
                var operation = new GroupRebalanceOperation(TARGET);
                var start = new CountDownLatch(1);
                var callback = operation.result().handle((value, problem) -> {
                    assertFalse(Thread.holdsLock(operation));
                    assertEquals(problem == null ? RebalanceStatus.Phase.COMPLETED
                            : RebalanceStatus.Phase.BLOCKED, operation.status().phase());
                    return null;
                });
                var success = workers.executor().submit(() -> {
                    start.await();
                    operation.complete(ACTUAL);
                    return null;
                });
                var stopped = workers.executor().submit(() -> {
                    start.await();
                    operation.fail(new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED));
                    return null;
                });
                start.countDown();
                success.get(5, TimeUnit.SECONDS);
                stopped.get(5, TimeUnit.SECONDS);
                callback.get(5, TimeUnit.SECONDS);
                assertTerminalAbsorbsLateUpdates(operation);
            }
        }
    }

    private static void assertTerminalAbsorbsLateUpdates(GroupRebalanceOperation operation) {
        var terminal = operation.status();
        operation.observed(ACTUAL, new RebalanceAction.Complete());
        operation.retry(RebalanceFailure.Reason.TIMEOUT);
        operation.complete(ACTUAL);
        operation.fail(new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED));
        operation.failUnexpected(new IllegalStateException("late"));
        assertSame(terminal, operation.status());
    }
}
