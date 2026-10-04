package io.hyperraft.control.group;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.util.Objects;
import java.util.Set;

/**
 * Exposes the existing Snapshot service through Client administration.
 *
 * <p>The capture result and a fresh durable descriptor must agree before
 * success. A lost reply is reconciled against the previously observed
 * boundary; an unchanged boundary after loss is indeterminate.
 */
public final class SnapshotControl {
    private final ClusterId clusterId;
    private final AuthorizationPolicy authorization;
    private final OperationCoordinator operations;
    private final GroupAdministration administration;

    public SnapshotControl(ClusterId clusterId, AuthorizationPolicy authorization,
                           OperationCoordinator operations,
                           GroupAdministration administration) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.administration = Objects.requireNonNull(administration, "administration");
    }

    public SnapshotView inspect(ControlPrincipal principal, GroupId groupId) {
        ControlResource.Group resource = resource(groupId);
        authorization.require(principal, Permission.GROUP_READ, resource);
        return administration.snapshot(groupId);
    }

    public OperationView trigger(ControlPrincipal principal, GroupId groupId,
                                 String idempotencyKey) {
        ControlResource.Group resource = resource(groupId);
        return operations.submit(principal, Permission.SNAPSHOT_TRIGGER,
                OperationType.SNAPSHOT_CAPTURE, resource, Set.of(resource),
                idempotencyKey, "capture", ignored -> capture(groupId));
    }

    private void capture(GroupId groupId) {
        SnapshotView before = administration.snapshot(groupId);
        SnapshotView returned = null;
        try {
            returned = administration.captureSnapshot(groupId);
        } catch (ControlFailure failure) {
            if (failure.code() != ControlFailure.Code.INDETERMINATE
                    && failure.code() != ControlFailure.Code.TIMEOUT
                    && failure.code() != ControlFailure.Code.TARGET_UNAVAILABLE) {
                throw failure;
            }
        }
        SnapshotView actual = administration.snapshot(groupId);
        if (!actual.present() || (returned != null &&
                actual.lastIncludedIndex() < returned.lastIncludedIndex())
                || (returned == null && actual.lastIncludedIndex()
                        <= before.lastIncludedIndex())) {
            throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
        }
    }

    private ControlResource.Group resource(GroupId groupId) {
        return new ControlResource.Group(clusterId, Objects.requireNonNull(groupId, "groupId"));
    }
}
