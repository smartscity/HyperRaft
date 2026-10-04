package io.hyperraft.control.operation;

import io.hyperraft.control.security.AuthorizationFailure;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OperationCoordinatorTest {
    private final ClusterId cluster = new ClusterId("cluster");
    private final ControlResource.Group group =
            new ControlResource.Group(cluster, new GroupId("group"));
    private final ControlPrincipal admin = new ControlPrincipal("admin", Set.of(
            new RoleAssignment(Role.ADMIN, new ControlResource.Cluster(cluster))));

    @Test
    void idempotencyAndResourceConflictDoNotDuplicateAcceptedMutation() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch audited = new CountDownLatch(1);
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<ControlAuditEvent> event = new AtomicReference<>();
        try (OperationCoordinator coordinator = new OperationCoordinator(
                new AuthorizationPolicy(), recorded -> {
                    if (recorded.outcome().terminal()) {
                        event.set(recorded);
                        audited.countDown();
                    }
                }, 1, 1, 4)) {
            OperationView first = coordinator.submit(admin,
                    Permission.MEMBERSHIP_CHANGE, OperationType.MEMBERSHIP_CHANGE,
                    group, Set.of(group), "key-1", "add-learner", operation -> {
                        executions.incrementAndGet();
                        entered.countDown();
                        await(release);
                    });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            OperationView duplicate = coordinator.submit(admin,
                    Permission.MEMBERSHIP_CHANGE, OperationType.MEMBERSHIP_CHANGE,
                    group, Set.of(group), "key-1", "add-learner", operation ->
                            executions.incrementAndGet());
            assertEquals(first.id(), duplicate.id());
            assertEquals(ControlFailure.Code.OPERATION_CONFLICT,
                    assertThrows(ControlFailure.class, () -> coordinator.submit(admin,
                            Permission.MEMBERSHIP_CHANGE, OperationType.MEMBERSHIP_CHANGE,
                            group, Set.of(group), "key-1", "remove-voter",
                            operation -> {})).code());
            assertEquals(ControlFailure.Code.OPERATION_CONFLICT,
                    assertThrows(ControlFailure.class, () -> coordinator.submit(admin,
                            Permission.MEMBERSHIP_CHANGE, OperationType.MEMBERSHIP_CHANGE,
                            group, Set.of(group), "key-2", "add-learner",
                            operation -> {})).code());
            release.countDown();
            assertTrue(audited.await(5, TimeUnit.SECONDS));
            assertEquals(1, executions.get());
            assertEquals(OperationStatus.SUCCEEDED, coordinator.get(admin, first.id()).status());
            assertEquals(Permission.MEMBERSHIP_CHANGE, event.get().permission());
            assertEquals("admin", event.get().principalId());
        }
    }

    @Test
    void fullLaneRejectsAndQueuedCancellationDoesNotExecute() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch audited = new CountDownLatch(2);
        AtomicInteger queuedExecutions = new AtomicInteger();
        ControlResource.Group second =
                new ControlResource.Group(cluster, new GroupId("second"));
        ControlResource.Group third =
                new ControlResource.Group(cluster, new GroupId("third"));
        try (OperationCoordinator coordinator = new OperationCoordinator(
                new AuthorizationPolicy(), recorded -> {
                    if (recorded.outcome().terminal()) {
                        audited.countDown();
                    }
                }, 1, 1, 4)) {
            coordinator.submit(admin, Permission.REBALANCE_EXECUTE,
                    OperationType.REBALANCE, group, Set.of(group), "a", "target-a",
                    operation -> {
                        entered.countDown();
                        await(release);
                    });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            OperationView queued = coordinator.submit(admin,
                    Permission.REBALANCE_EXECUTE, OperationType.REBALANCE,
                    second, Set.of(second), "b", "target-b",
                    operation -> queuedExecutions.incrementAndGet());
            assertEquals(ControlFailure.Code.BACKPRESSURE,
                    assertThrows(ControlFailure.class, () -> coordinator.submit(admin,
                            Permission.REBALANCE_EXECUTE, OperationType.REBALANCE,
                            third, Set.of(third), "c", "target-c",
                            operation -> {})).code());
            assertEquals(OperationStatus.CANCELLED,
                    coordinator.cancel(admin, queued.id()).status());
            release.countDown();
            assertTrue(audited.await(5, TimeUnit.SECONDS));
            assertEquals(0, queuedExecutions.get());
            assertEquals(OperationStatus.CANCELLED,
                    coordinator.get(admin, queued.id()).status());
        }
    }

    @Test
    void unauthorizedPrincipalCannotConsumeAdmission() {
        ControlPrincipal viewer = new ControlPrincipal("viewer", Set.of(
                new RoleAssignment(Role.VIEWER, new ControlResource.Cluster(cluster))));
        try (OperationCoordinator coordinator = new OperationCoordinator(
                new AuthorizationPolicy(), ignored -> {}, 1, 1, 3)) {
            assertThrows(AuthorizationFailure.class, () -> coordinator.submit(viewer,
                    Permission.NODE_DRAIN, OperationType.NODE_DRAIN, group,
                    Set.of(group), "key", "request", operation -> {}));
            assertFalse(coordinator.list(admin, new ControlResource.Cluster(cluster),
                    0, 10).iterator().hasNext());
        }
    }

    private static void await(CountDownLatch release) {
        try {
            if (!release.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("test did not release operation");
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
