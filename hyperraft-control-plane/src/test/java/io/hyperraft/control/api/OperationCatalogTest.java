package io.hyperraft.control.api;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.leadership.TransferReason;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.rebalance.plan.RebalancePlanFailure;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Map;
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

            var errors = new AdminErrors(catalog);
            var conflict = new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT, operation.id());
            var visible = errors.response(viewer, conflict);
            assertEquals(409, visible.status());
            assertEquals(operation.id().value().toString(),
                    ((Map<?, ?>) visible.body()).get("blockingOperationId"));
            var hidden = errors.response(restricted, conflict);
            assertEquals(409, hidden.status());
            assertFalse(((Map<?, ?>) hidden.body()).containsKey("blockingOperationId"));
        }
    }

    /**
     * Preserves per-capability retry guidance for the same HTTP status and
     * represents revisions beyond JavaScript's exact integer range as text.
     */
    @Test
    void errorResponsesKeepAdmissionPressureDistinctFromFullDurableStorage() {
        try (var work = new OperationCoordinator(new AuthorizationPolicy(), ignored -> {}, 1, 2, 8)) {
            var errors = new AdminErrors(new OperationCatalog(work, null, null));
            var busy = errors.response(null, new TransferControlFailure(TransferReason.BACKPRESSURE));
            assertEquals(429, busy.status());
            assertEquals(true, ((Map<?, ?>) busy.body()).get("retryable"));
            var full = errors.response(null, new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_STORE_FULL));
            assertEquals(429, full.status());
            assertEquals(false, ((Map<?, ?>) full.body()).get("retryable"));
            var changed = errors.response(null, new RebalancePlanFailure(
                    RebalancePlanFailure.Reason.VIEW_CHANGED, Long.MAX_VALUE));
            assertEquals(409, changed.status());
            assertEquals(Long.toString(Long.MAX_VALUE), ((Map<?, ?>) changed.body()).get("operationRevision"));
        }
    }
}
