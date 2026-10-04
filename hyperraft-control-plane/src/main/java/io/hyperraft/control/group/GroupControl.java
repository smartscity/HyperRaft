package io.hyperraft.control.group;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.ControlOperation;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;

/**
 * Owns Group inspection, Membership goal reconciliation, and Leader transfer.
 *
 * <p>Mutations are admitted through one shared Control operation lane. The
 * underlying Raft subsystem owns the change; a successful Control operation
 * requires a fresh actual-state observation, including after a lost reply.
 */
public final class GroupControl {
    private final ClusterId clusterId;
    private final AuthorizationPolicy authorization;
    private final OperationCoordinator operations;
    private final GroupAdministration administration;
    private final Duration reconciliationLimit;

    public GroupControl(ClusterId clusterId, AuthorizationPolicy authorization,
                        OperationCoordinator operations, GroupAdministration administration,
                        Duration reconciliationLimit) {
        this.clusterId = Objects.requireNonNull(clusterId, "clusterId");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.administration = Objects.requireNonNull(administration, "administration");
        this.reconciliationLimit = Objects.requireNonNull(reconciliationLimit,
                "reconciliationLimit");
        if (reconciliationLimit.isZero() || reconciliationLimit.isNegative()) {
            throw new IllegalArgumentException("reconciliationLimit");
        }
    }

    public GroupView inspect(ControlPrincipal principal, GroupId groupId) {
        ControlResource.Group resource = resource(groupId);
        authorization.require(principal, Permission.GROUP_READ, resource);
        return view(administration.observe(groupId));
    }

    public OperationView changeMembership(ControlPrincipal principal, GroupId groupId,
                                          AdminCommand.ChangeMembership request,
                                          String idempotencyKey) {
        Objects.requireNonNull(request, "request");
        ControlResource.Group resource = resource(groupId);
        return operations.submit(principal, Permission.MEMBERSHIP_CHANGE,
                OperationType.MEMBERSHIP_CHANGE, resource, Set.of(resource),
                idempotencyKey, request.toString(), operation ->
                        reconcileMembership(groupId, request, operation));
    }

    public OperationView transferLeadership(ControlPrincipal principal, GroupId groupId,
                                            NodeId target, String idempotencyKey) {
        Objects.requireNonNull(target, "target");
        ControlResource.Group resource = resource(groupId);
        return operations.submit(principal, Permission.LEADERSHIP_TRANSFER,
                OperationType.LEADERSHIP_TRANSFER, resource, Set.of(resource),
                idempotencyKey, target.value(), operation ->
                        reconcileLeadership(groupId, target, operation));
    }

    private void reconcileMembership(GroupId groupId,
                                     AdminCommand.ChangeMembership request,
                                     ControlOperation operation) {
        for (int attempt = 0; attempt < 3; attempt++) {
            GroupView before = view(administration.observe(groupId));
            if (MembershipGoal.satisfied(before, request)) {
                return;
            }
            if (before.membershipChangeInProgress()) {
                throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
            }
            if (operation.cancellationRequested()) {
                return;
            }
            try {
                administration.changeMembership(groupId, request);
            } catch (ControlFailure failure) {
                if (failure.code() == ControlFailure.Code.NOT_LEADER) {
                    continue;
                }
                if (!ambiguous(failure.code())) {
                    throw failure;
                }
            }
            observeUntil(groupId, actual -> MembershipGoal.satisfied(actual, request));
            return;
        }
        throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
    }

    private void reconcileLeadership(GroupId groupId, NodeId target,
                                     ControlOperation operation) {
        for (int attempt = 0; attempt < 3; attempt++) {
            GroupView before = view(administration.observe(groupId));
            if (target.equals(before.leader())) {
                return;
            }
            if (!before.membership().isVoter(target)
                    || !before.hostedNodes().contains(target)) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
            var candidate = before.replicas().get(target);
            if (candidate != null && (!candidate.available()
                    || candidate.matchIndex() < before.commitIndex())) {
                throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
            }
            if (operation.cancellationRequested()) {
                return;
            }
            try {
                administration.transferLeadership(groupId, target);
            } catch (ControlFailure failure) {
                if (failure.code() == ControlFailure.Code.NOT_LEADER) {
                    continue;
                }
                if (!ambiguous(failure.code())) {
                    throw failure;
                }
            }
            observeUntil(groupId, actual -> target.equals(actual.leader()));
            return;
        }
        throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
    }

    private void observeUntil(GroupId groupId,
                              java.util.function.Predicate<GroupView> goal) {
        long deadline = System.nanoTime() + reconciliationLimit.toNanos();
        do {
            try {
                if (goal.test(view(administration.observe(groupId)))) {
                    return;
                }
            } catch (ControlFailure failure) {
                if (!ambiguous(failure.code())) {
                    throw failure;
                }
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
            }
            LockSupport.parkNanos(Duration.ofMillis(25).toNanos());
        } while (System.nanoTime() - deadline < 0);
        throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
    }

    private static boolean ambiguous(ControlFailure.Code code) {
        return code == ControlFailure.Code.TIMEOUT
                || code == ControlFailure.Code.INDETERMINATE
                || code == ControlFailure.Code.TARGET_UNAVAILABLE
                || code == ControlFailure.Code.NOT_LEADER;
    }

    private static GroupView view(RebalanceObservation observed) {
        return new GroupView(observed.groupId(), observed.membership(),
                observed.leader(), observed.term(), observed.commitIndex(),
                observed.appliedIndex(), observed.hostedNodes(),
                observed.membershipChangeInProgress(), observed.replicas());
    }

    private ControlResource.Group resource(GroupId groupId) {
        return new ControlResource.Group(clusterId, Objects.requireNonNull(groupId, "groupId"));
    }
}
