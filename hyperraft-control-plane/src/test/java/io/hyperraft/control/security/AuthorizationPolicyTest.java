package io.hyperraft.control.security;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthorizationPolicyTest {
    private final AuthorizationPolicy policy = new AuthorizationPolicy();
    private final ClusterId first = new ClusterId("first");
    private final ClusterId second = new ClusterId("second");
    private final GroupId group = new GroupId("payments");

    @Test
    void deniesMissingIdentityAndViewerMutation() {
        ControlResource.Group resource = new ControlResource.Group(first, group);
        ControlPrincipal viewer = new ControlPrincipal("viewer", Set.of(
                new RoleAssignment(Role.VIEWER, new ControlResource.Cluster(first))));

        assertThrows(AuthorizationFailure.class,
                () -> policy.require(null, Permission.GROUP_READ, resource));
        assertDoesNotThrow(() -> policy.require(viewer, Permission.GROUP_READ, resource));
        assertThrows(AuthorizationFailure.class,
                () -> policy.require(viewer, Permission.MEMBERSHIP_CHANGE, resource));
    }

    @Test
    void resourceGrantsDoNotCrossClusterOrResourceKind() {
        ControlPrincipal operator = new ControlPrincipal("operator", Set.of(
                new RoleAssignment(Role.OPERATOR, new ControlResource.Group(first, group))));

        assertDoesNotThrow(() -> policy.require(operator, Permission.MEMBERSHIP_CHANGE,
                new ControlResource.Group(first, group)));
        assertThrows(AuthorizationFailure.class,
                () -> policy.require(operator, Permission.MEMBERSHIP_CHANGE,
                        new ControlResource.Group(second, group)));
        assertThrows(AuthorizationFailure.class,
                () -> policy.require(operator, Permission.NODE_DRAIN,
                        new ControlResource.Node(first, new NodeId("node-1"))));
    }

    @Test
    void adminCannotBypassResourceScope() {
        ControlPrincipal admin = new ControlPrincipal("admin", Set.of(
                new RoleAssignment(Role.ADMIN, new ControlResource.Cluster(first))));

        assertDoesNotThrow(() -> policy.require(admin, Permission.NODE_DRAIN,
                new ControlResource.Node(first, new NodeId("node-1"))));
        assertThrows(AuthorizationFailure.class,
                () -> policy.require(admin, Permission.NODE_DRAIN,
                        new ControlResource.Node(second, new NodeId("node-1"))));
    }
}
