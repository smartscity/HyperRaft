package io.hyperraft.control.group;

import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.rebalance.ReplicaObservation;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Role;
import io.hyperraft.control.security.RoleAssignment;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.transport.rpc.AdminCommand;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroupControlTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final NodeId C = new NodeId("c");
    private static final NodeId D = new NodeId("d");
    private static final ControlPrincipal ADMIN = new ControlPrincipal("admin", Set.of(
            new RoleAssignment(Role.ADMIN, new ControlResource.Cluster(CLUSTER))));

    @Test
    void lostMembershipReplyStillCompletesOnlyAfterObservingActualStableState()
            throws Exception {
        FakeAdministration backend = new FakeAdministration();
        CountDownLatch audited = new CountDownLatch(1);
        try (OperationCoordinator operations = new OperationCoordinator(
                new AuthorizationPolicy(), event -> {
                    if (event.outcome().terminal()) {
                        audited.countDown();
                    }
                }, 1, 2, 8)) {
            GroupControl control = control(operations, backend);
            OperationView accepted = control.changeMembership(ADMIN, GROUP,
                    new AdminCommand.ChangeMembership(
                            AdminCommand.ChangeMembership.Action.ADD_LEARNER,
                            D, null, false), "add-d");
            assertTrue(audited.await(5, TimeUnit.SECONDS));
            assertEquals(OperationStatus.SUCCEEDED,
                    operations.get(ADMIN, accepted.id()).status());
            assertEquals(1, backend.membershipCalls.get());
            assertTrue(control.inspect(ADMIN, GROUP).membership()
                    .configuration().learners().contains(D));

            OperationView repeated = control.changeMembership(ADMIN, GROUP,
                    new AdminCommand.ChangeMembership(
                            AdminCommand.ChangeMembership.Action.ADD_LEARNER,
                            D, null, false), "another-key");
            assertEquals(OperationStatus.SUCCEEDED,
                    awaitStatus(operations, repeated).status());
            assertEquals(1, backend.membershipCalls.get());
        }
    }

    @Test
    void lostLeadershipReplyReconcilesObservedLeader() throws Exception {
        FakeAdministration backend = new FakeAdministration();
        CountDownLatch audited = new CountDownLatch(1);
        try (OperationCoordinator operations = new OperationCoordinator(
                new AuthorizationPolicy(), event -> {
                    if (event.outcome().terminal()) {
                        audited.countDown();
                    }
                }, 1, 2, 8)) {
            OperationView accepted = control(operations, backend)
                    .transferLeadership(ADMIN, GROUP, B, "transfer-b");
            assertTrue(audited.await(5, TimeUnit.SECONDS));
            assertEquals(OperationStatus.SUCCEEDED,
                    operations.get(ADMIN, accepted.id()).status());
            assertEquals(B, backend.leader);
        }
    }

    @Test
    void explicitNotLeaderReobservesBeforeRetryingTransfer() throws Exception {
        FakeAdministration backend = new FakeAdministration();
        backend.rejectTransferOnce = true;
        CountDownLatch audited = new CountDownLatch(1);
        try (OperationCoordinator operations = new OperationCoordinator(
                new AuthorizationPolicy(), event -> {
                    if (event.outcome().terminal()) {
                        audited.countDown();
                    }
                }, 1, 2, 8)) {
            OperationView accepted = control(operations, backend)
                    .transferLeadership(ADMIN, GROUP, B, "transfer-after-election");
            assertTrue(audited.await(5, TimeUnit.SECONDS));
            assertEquals(OperationStatus.SUCCEEDED,
                    operations.get(ADMIN, accepted.id()).status());
            assertEquals(2, backend.transferCalls.get());
            assertEquals(B, backend.leader);
        }
    }

    private static GroupControl control(OperationCoordinator operations,
                                        GroupAdministration administration) {
        return new GroupControl(CLUSTER, new AuthorizationPolicy(), operations,
                administration, Duration.ofSeconds(1));
    }

    private static OperationView awaitStatus(OperationCoordinator operations,
                                             OperationView accepted) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        OperationView current;
        do {
            current = operations.get(ADMIN, accepted.id());
            if (current.status().terminal()) {
                return current;
            }
            Thread.sleep(10);
        } while (System.nanoTime() - deadline < 0);
        return current;
    }

    private static final class FakeAdministration implements GroupAdministration {
        private volatile GroupMembership membership = GroupMembership.bootstrap(
                GroupMembershipConfig.voters(Set.of(A, B, C)));
        private volatile NodeId leader = A;
        private volatile long commitIndex = 5;
        private final AtomicInteger membershipCalls = new AtomicInteger();
        private final AtomicInteger transferCalls = new AtomicInteger();
        private boolean rejectTransferOnce;

        @Override
        public RebalanceObservation observe(GroupId groupId) {
            return new RebalanceObservation(groupId, membership, leader, commitIndex,
                    false, Map.of(A, new ReplicaObservation(A, true, true, 5, false),
                            B, new ReplicaObservation(B, true, true, 5, false),
                            C, new ReplicaObservation(C, true, true, 5, false),
                            D, new ReplicaObservation(D, true,
                                    membership.configuration().learners().contains(D),
                                    5, false)));
        }

        @Override
        public void changeMembership(GroupId groupId,
                                     AdminCommand.ChangeMembership change) {
            membershipCalls.incrementAndGet();
            membership = new GroupMembership(new StableMembership(
                    new GroupMembershipConfig(Set.of(A, B, C), Set.of(D))), 6);
            commitIndex = 6;
            throw new io.hyperraft.control.operation.ControlFailure(
                    io.hyperraft.control.operation.ControlFailure.Code.INDETERMINATE);
        }

        @Override
        public void transferLeadership(GroupId groupId, NodeId target) {
            if (rejectTransferOnce && transferCalls.incrementAndGet() == 1) {
                throw new io.hyperraft.control.operation.ControlFailure(
                        io.hyperraft.control.operation.ControlFailure.Code.NOT_LEADER);
            }
            if (!rejectTransferOnce) {
                transferCalls.incrementAndGet();
            }
            leader = target;
            throw new io.hyperraft.control.operation.ControlFailure(
                    io.hyperraft.control.operation.ControlFailure.Code.INDETERMINATE);
        }

        @Override
        public SnapshotView snapshot(GroupId groupId) {
            return new SnapshotView(false, 0, 0, 0);
        }

        @Override
        public SnapshotView captureSnapshot(GroupId groupId) {
            return new SnapshotView(true, 5, 1, 10);
        }
    }
}
