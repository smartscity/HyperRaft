package io.hyperraft.control.cluster;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.ControlOperation;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.control.rebalance.RebalanceExecutor;
import io.hyperraft.control.rebalance.RebalanceFailure;
import io.hyperraft.control.rebalance.RebalanceObservation;
import io.hyperraft.control.rebalance.RebalanceStatus;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.StableMembership;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Authorizes desired Placement execution and exposes the owning Executor view.
 *
 * <p>The submitted target must match a fresh pure Planner result. The
 * Rebalance Executor alone performs safe one-action reconciliation. Control
 * operation status is only a caller-facing wrapper around its actual result.
 */
public final class RebalanceControl {
    private final ControlInventory inventory;
    private final PlacementControl placement;
    private final RebalanceExecutor executor;
    private final OperationCoordinator operations;
    private final AuthorizationPolicy authorization;
    private final Duration deadline;

    public RebalanceControl(ControlInventory inventory, PlacementControl placement,
                            RebalanceExecutor executor, OperationCoordinator operations,
                            AuthorizationPolicy authorization, Duration deadline) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.placement = Objects.requireNonNull(placement, "placement");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.deadline = Objects.requireNonNull(deadline, "deadline");
        if (deadline.isZero() || deadline.isNegative()) {
            throw new IllegalArgumentException("deadline");
        }
    }

    public RebalanceStatus inspect(ControlPrincipal principal, GroupId groupId) {
        ControlResource.Group resource = resource(groupId);
        authorization.require(principal, Permission.GROUP_READ, resource);
        RebalanceStatus view = executor.statuses().get(groupId);
        if (view == null) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return view;
    }

    public OperationView execute(ControlPrincipal principal, GroupPlacementTarget target,
                                 String idempotencyKey) {
        Objects.requireNonNull(target, "target");
        ControlResource.Group resource = resource(target.groupId());
        return operations.submit(principal, Permission.REBALANCE_EXECUTE,
                OperationType.REBALANCE, resource, Set.of(resource), idempotencyKey,
                fingerprint(target), operation -> {
                    GroupPlacementTarget planned = placement.calculate()
                            .targets().get(target.groupId());
                    if (!target.equals(planned)) {
                        throw new ControlFailure(ControlFailure.Code.OPERATION_CONFLICT);
                    }
                    converge(target, operation);
                });
    }

    private static String fingerprint(GroupPlacementTarget target) {
        return "V:" + target.voters().stream().map(NodeId::value).sorted()
                .collect(java.util.stream.Collectors.joining(","))
                + ";L:" + target.learners().stream().map(NodeId::value).sorted()
                .collect(java.util.stream.Collectors.joining(","));
    }

    /**
     * Runs a preauthorized target to observed convergence for Node drain.
     *
     * <p>Only an admitted Control operation may call this method. The owning
     * Rebalance Executor remains responsible for safe migration steps.
     */
    public void converge(GroupPlacementTarget target) {
        converge(target, null);
    }

    /**
     * Reconciles a target while retaining sampled executor phases in its operation.
     *
     * <p>Phase sampling changes no command, deadline, cancellation or success rule.
     */
    public void converge(GroupPlacementTarget target,
                         ControlOperation operation) {
        try {
            var result = executor.submit(target);
            long expires = System.nanoTime() + deadline.toNanos();
            RebalanceObservation actual;
            while (true) {
                recordPhase(target, operation);
                long remaining = expires - System.nanoTime();
                if (remaining <= 0) {
                    throw new TimeoutException();
                }
                try {
                    actual = result.get(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(100)),
                            TimeUnit.NANOSECONDS);
                    break;
                } catch (TimeoutException waiting) {
                    if (System.nanoTime() - expires >= 0) {
                        throw waiting;
                    }
                }
            }
            recordPhase(target, operation);
            if (!(actual.membership().configuration()
                    instanceof StableMembership stable)
                    || !stable.members().voters().equals(target.voters())
                    || !stable.members().learners().equals(target.learners())
                    || !actual.hostedNodes().equals(target.nodes())) {
                throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
            }
        } catch (TimeoutException failure) {
            throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ControlFailure(ControlFailure.Code.INDETERMINATE);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RebalanceFailure typed) {
                throw new ControlFailure(switch (typed.reason()) {
                    case BACKPRESSURE -> ControlFailure.Code.BACKPRESSURE;
                    case INVALID_TARGET, INVALID_ACTUAL_MEMBERSHIP ->
                            ControlFailure.Code.INVALID_REQUEST;
                    case TARGET_CHANGED, MEMBERSHIP_CHANGE_IN_PROGRESS,
                            MEMBERSHIP_CONFLICT, REPLICA_BUSY ->
                            ControlFailure.Code.OPERATION_CONFLICT;
                    case TIMEOUT, NOT_LEADER, LEADERSHIP_CHANGED,
                            TARGET_UNAVAILABLE -> ControlFailure.Code.INDETERMINATE;
                    case SERVER_STOPPED -> ControlFailure.Code.STOPPED;
                    case LEADERSHIP_TRANSFER_FAILED, REPLICA_CREATE_FAILED,
                            REPLICA_REMOVE_FAILED, INTERNAL_FAILURE ->
                            ControlFailure.Code.INTERNAL_ERROR;
                });
            }
            throw new ControlFailure(ControlFailure.Code.INTERNAL_ERROR);
        } finally {
            recordPhase(target, operation);
        }
    }

    private void recordPhase(GroupPlacementTarget target,
                             ControlOperation operation) {
        if (operation != null) {
            RebalanceStatus view = executor.statuses().get(target.groupId());
            if (view != null) {
                operation.rebalancePhase(target.groupId(), view.phase());
            }
        }
    }

    private ControlResource.Group resource(GroupId groupId) {
        if (!inventory.contains(groupId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return new ControlResource.Group(inventory.clusterId(), groupId);
    }
}
