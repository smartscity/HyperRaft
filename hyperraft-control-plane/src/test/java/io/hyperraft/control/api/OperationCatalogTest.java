package io.hyperraft.control.api;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OperationCatalogTest {
    @Test
    void blockingOperationLinkRequiresItsOwnReadPermission() {
        var resource = new ControlResource.Group(new ClusterId("cluster"), new GroupId("group"));
        var other = new ControlResource.Group(resource.clusterId(), new GroupId("other"));
        var admin = new ControlPrincipal("admin", Set.of(new RoleAssignment(Role.ADMIN, resource)));
        var viewer = new ControlPrincipal("viewer", Set.of(new RoleAssignment(Role.VIEWER, resource)));
        var restricted = new ControlPrincipal("restricted", Set.of(new RoleAssignment(Role.VIEWER, other)));
        try (var work = new OperationCoordinator(new AuthorizationPolicy(), ignored -> {}, 1, 2, 8)) {
            var operation = work.submit(admin, Permission.SNAPSHOT_TRIGGER, OperationType.SNAPSHOT_CAPTURE,
                    resource, Set.of(resource), "snapshot", "snapshot", ignored -> {});
            var catalog = new OperationCatalog(work, null, null);
            assertEquals(operation.id().value().toString(), catalog.visibleBlocker(viewer, operation.id()));
            assertNull(catalog.visibleBlocker(restricted, operation.id()));
            assertNull(catalog.visibleBlocker(viewer, OperationId.create()));
            assertNull(catalog.visibleBlocker(null, operation.id()));
        }
    }
}
