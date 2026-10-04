package io.hyperraft.control.operation;

import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileOperationAdmissionStoreTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");

    @TempDir
    Path directory;

    @Test
    void receiptsRoundTripEveryResourceAndRejectCorruption() throws Exception {
        FileOperationAdmissionStore store = new FileOperationAdmissionStore(
                directory, CLUSTER, 10);
        String hash = "ab".repeat(32);
        List<StoredAdmission> receipts = List.of(
                receipt(new ControlResource.Cluster(CLUSTER), hash),
                receipt(new ControlResource.Node(CLUSTER, new NodeId("node")), hash),
                receipt(new ControlResource.Group(CLUSTER, new GroupId("group")), hash));
        store.save(receipts);
        assertEquals(receipts, new FileOperationAdmissionStore(
                directory, CLUSTER, 10).load());
        Files.write(directory.resolve("operation-admissions.bin.tmp"), new byte[] {1});
        assertEquals(receipts, store.load());
        assertThrows(RuntimeException.class, () -> new FileOperationAdmissionStore(
                directory, new ClusterId("other"), 10).load());
        Path file = directory.resolve("operation-admissions.bin");
        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 1;
        Files.write(file, bytes);
        assertThrows(RuntimeException.class, store::load);
    }

    @Test
    void restartReturnsIndeterminateReceiptWithoutRunningDuplicate() throws Exception {
        ControlResource.Group resource = new ControlResource.Group(
                CLUSTER, new GroupId("group"));
        ControlPrincipal principal = new ControlPrincipal("admin", Set.of(
                new RoleAssignment(Role.ADMIN, new ControlResource.Cluster(CLUSTER))));
        AtomicInteger executions = new AtomicInteger();
        CountDownLatch completed = new CountDownLatch(1);
        OperationId id;
        try (OperationCoordinator coordinator = new OperationCoordinator(
                new AuthorizationPolicy(), event -> {
                    if (event.outcome().terminal()) {
                        completed.countDown();
                    }
                },
                1, 1, 8, new FileOperationAdmissionStore(directory, CLUSTER, 8))) {
            id = coordinator.submit(principal, Permission.MEMBERSHIP_CHANGE,
                    OperationType.MEMBERSHIP_CHANGE, resource, Set.of(resource),
                    "retry-key", "desired-membership", ignored ->
                            executions.incrementAndGet()).id();
            assertTrue(completed.await(5, TimeUnit.SECONDS));
        }
        try (OperationCoordinator restarted = new OperationCoordinator(
                new AuthorizationPolicy(), ignored -> {}, 1, 1, 8,
                new FileOperationAdmissionStore(directory, CLUSTER, 8))) {
            OperationView duplicate = restarted.submit(principal,
                    Permission.MEMBERSHIP_CHANGE, OperationType.MEMBERSHIP_CHANGE,
                    resource, Set.of(resource), "retry-key", "desired-membership",
                    ignored -> executions.incrementAndGet());
            assertEquals(id, duplicate.id());
            assertEquals(OperationStatus.INDETERMINATE, duplicate.status());
            assertEquals(1, executions.get());
            assertEquals(ControlFailure.Code.OPERATION_CONFLICT,
                    assertThrows(ControlFailure.class, () -> restarted.submit(
                            principal, Permission.MEMBERSHIP_CHANGE,
                            OperationType.MEMBERSHIP_CHANGE, resource,
                            Set.of(resource), "retry-key", "different",
                            ignored -> {})).code());
        }
    }

    private StoredAdmission receipt(ControlResource resource, String hash) {
        return new StoredAdmission(OperationId.create(), OperationType.NODE_DRAIN,
                resource, "operator", "key", hash, Instant.now());
    }
}
