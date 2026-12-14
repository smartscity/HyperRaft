package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.operation.ControlAuditEvent;
import io.hyperraft.control.operation.ControlAuditSink;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.placement.PlacementPlanner;
import io.hyperraft.control.rebalance.RebalancePlanner;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Authorizes immutable previews and single bound executions without owning protocol state.
 *
 * <p>Preview and preflight callers use a bounded off-Raft lane. Only admission
 * and scheduling serialize on this facade; network scans do not hold its monitor.
 * The store, workers, step execution and S1 child owner retain distinct lifecycles.
 */
public final class RebalancePlanControl implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(RebalancePlanControl.class.getName());
    private final ClusterId cluster;
    private final RebalancePlanStore store;
    private final RebalancePlanBuilder builder;
    private final RebalancePreconditions preconditions;
    private final RebalanceWork work;
    private final RebalanceExecution execution;
    private final RebalanceRecovery recovery;
    private final AuthorizationPolicy authorization;
    private final ControlAuditSink audit;

    public RebalancePlanControl(ControlInventory inventory, RebalancePlanStore store,
                                GovernedAdministration administration, LeadershipControl leadership,
                                OperationCoordinator workers, AuthorizationPolicy authorization,
                                ControlAuditSink audit) {
        cluster = inventory.clusterId();
        this.store = Objects.requireNonNull(store);
        this.authorization = Objects.requireNonNull(authorization);
        this.audit = Objects.requireNonNull(audit);
        leadership.validateRebalanceParents((parent, child) -> store.operations().stream()
                .anyMatch(operation -> operation.operationId().equals(parent) && !operation.released()
                        && operation.stage() instanceof RebalanceStage.Transfer transfer
                        && transfer.childId().equals(child)));
        work = new RebalanceWork(workers);
        var observer = new RebalanceObserver(cluster, store.authorityId(), administration);
        builder = new RebalancePlanBuilder(inventory, observer, new PlacementPlanner());
        preconditions = new RebalancePreconditions(inventory, observer);
        var stepObserver = new RebalanceStepObserver(administration, observer);
        var steps = new RebalanceStepExecution(store, administration, preconditions, stepObserver);
        execution = new RebalanceExecution(store, preconditions,
                new RebalancePlanner(inventory.topology()), steps, leadership);
        recovery = new RebalanceRecovery(store, administration, observer, stepObserver,
                preconditions, execution, leadership);
    }

    public PreparedRebalancePlan preview(ControlPrincipal principal, RebalancePlanRequest request, String key) {
        work.checkOpen();
        authorize(principal, Permission.PLACEMENT_PLAN, request.groupIds());
        String hash = keyHash(key);
        String fingerprint = RebalancePlanCodec.requestDigest(request);
        var existing = store.existing(principal.principalId(), hash, fingerprint);
        if (existing != null) {
            return existing;
        }
        var plan = builder.preview(UUID.randomUUID(), principal.principalId(), request, RebalanceReadBudget.preview());
        synchronized (this) {
            work.checkOpen();
            authorize(principal, Permission.PLACEMENT_PLAN, plan.scope());
            return store.create(plan, hash, fingerprint, System.currentTimeMillis());
        }
    }

    public PreparedRebalancePlan plan(ControlPrincipal principal, UUID id) {
        var plan = store.plan(id);
        authorize(principal, Permission.PLACEMENT_PLAN, plan.scope());
        return plan;
    }

    public RebalanceExecutionIntent execute(ControlPrincipal principal, UUID id, String digest,
                                             long revision, String key) {
        return executeReceipt(principal, id, digest, revision, key).operation();
    }

    public ExecutionReceipt executeReceipt(ControlPrincipal principal, UUID id, String digest,
                                            long revision, String key) {
        var plan = store.plan(id);
        authorize(principal, Permission.REBALANCE_EXECUTE, plan.scope());
        String keyHash = keyHash(key);
        if (!RebalancePlanCodec.digest(plan).equals(digest) || plan.planRevision() != revision) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_MISMATCH);
        }
        var existing = store.bound(id);
        if (existing != null) {
            return new ExecutionReceipt(existing, false);
        }
        if (plan.eligibility() != PreparedRebalancePlan.Eligibility.EXECUTABLE) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_BLOCKED);
        }
        if (plan.expiresAt() <= System.currentTimeMillis()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.PLAN_EXPIRED);
        }
        try {
            preconditions.check(plan, RebalanceProgress.empty(), RebalanceReadBudget.preview());
        } catch (RuntimeException changedWhileChecking) {
            existing = store.bound(id);
            if (existing != null) {
                return new ExecutionReceipt(existing, false);
            }
            if (changedWhileChecking instanceof RebalancePlanFailure failure && failure.conflict() != null) {
                throw RebalancePlanFailure.changed(failure.conflict().forScope(plan.scope()));
            }
            throw changedWhileChecking;
        }
        synchronized (this) {
            // A competing request may have consumed the same plan during this scan.
            existing = store.bound(id);
            if (existing != null) {
                return new ExecutionReceipt(existing, false);
            }
            work.checkAdmission();
            authorize(principal, Permission.REBALANCE_EXECUTE, plan.scope());
            preconditions.local(plan);
            var operation = store.admit(id, digest, revision, principal.principalId(), keyHash, System.currentTimeMillis());
            try {
                audit(principal, operation, Permission.REBALANCE_EXECUTE);
                work.submit(operation, plan.executionBudget(), task -> run(task, principal));
            } catch (RuntimeException rejected) {
                finishFailure(operation.operationId(), operation.attempt().attemptId(),
                        "ADMISSION_SCHEDULING_FAILED", 0, false, null);
                throw rejected;
            }
            return new ExecutionReceipt(operation, true);
        }
    }

    public RebalanceExecutionIntent get(ControlPrincipal principal, UUID id) {
        var operation = store.operation(id);
        authorize(principal, Permission.OPERATION_READ, store.plan(operation.planId()).scope());
        return operation;
    }

    public List<RebalanceExecutionIntent> list(ControlPrincipal principal, ControlResource scope) {
        authorization.require(principal, Permission.OPERATION_READ, scope);
        return store.operations().stream().filter(operation -> {
            var plan = store.plan(operation.planId());
            return scope instanceof ControlResource.Cluster && scope.clusterId().equals(cluster)
                    || scope instanceof ControlResource.Group group
                    && plan.scope().size() == 1 && plan.scope().contains(group.groupId().value());
        }).filter(operation -> {
            try {
                authorize(principal, Permission.OPERATION_READ, store.plan(operation.planId()).scope());
                return true;
            } catch (io.hyperraft.control.security.AuthorizationFailure denied) {
                return false;
            }
        }).toList();
    }

    /**
     * Exposes the bound identity under preview permission without disclosing operation details.
     */
    public UUID binding(ControlPrincipal principal, UUID planId) {
        plan(principal, planId);
        var bound = store.bound(planId);
        return bound == null ? null : bound.operationId();
    }

    public PreparedRebalancePlan operationPlan(ControlPrincipal principal, UUID id) {
        return store.plan(get(principal, id).planId());
    }

    /**
     * Returns the retained receipt for this key, independently of the current attempt.
     */
    public RebalanceAttempt recoveryReceipt(ControlPrincipal principal, UUID id, String key) {
        var operation = get(principal, id);
        String hash = keyHash(key);
        var receipts = new java.util.ArrayList<>(operation.previousAttempts());
        receipts.add(operation.attempt());
        return receipts.stream().filter(attempt -> attempt.principalId().equals(principal.principalId())
                        && attempt.keyHash().equals(hash) && attempt.mode() != RebalanceAttempt.Mode.EXECUTE)
                .findFirst().orElseThrow(() -> new RebalancePlanFailure(RebalancePlanFailure.Reason.NOT_FOUND));
    }

    public record ExecutionReceipt(RebalanceExecutionIntent operation, boolean newlyAdmitted) {}

    public boolean contains(UUID id) {
        try {
            store.operation(id);
            return true;
        } catch (RebalancePlanFailure failure) {
            if (failure.reason() != RebalancePlanFailure.Reason.NOT_FOUND) {
                throw failure;
            }
            return false;
        }
    }

    public boolean active(UUID id) {
        return work.active(id);
    }

    /**
     * Persists cancellation and stops subsequent sends; remote accepted work is not rolled back.
     */
    public synchronized RebalanceExecutionIntent cancel(ControlPrincipal principal, UUID id,
                                                         long expectedRevision, String key) {
        work.checkOpen();
        var current = get(principal, id);
        authorize(principal, Permission.OPERATION_CANCEL, store.plan(current.planId()).scope());
        String hash = keyHash(key);
        var previous = current.cancellation();
        if (previous != null && previous.principalId().equals(principal.principalId())
                && previous.keyHash().equals(hash)) {
            if (previous.expectedRevision() != expectedRevision) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.KEY_CONFLICT);
            }
            return current;
        }
        if (current.revision() != expectedRevision) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REVISION_CONFLICT, current.revision());
        }
        if (current.released() || previous != null && previous.attemptId().equals(current.attempt().attemptId())) {
            return current;
        }
        var cancellation = new RebalanceCancellation(UUID.randomUUID(), current.attempt().attemptId(),
                principal.principalId(), hash, expectedRevision, System.currentTimeMillis());
        var accepted = work.cancel(id, () -> store.update(id, expectedRevision, before -> before.toBuilder()
                .cancellation(cancellation).reason("CANCEL_REQUESTED").updatedAt(cancellation.requestedAt()).build()));
        audit(principal, accepted, Permission.OPERATION_CANCEL);
        return accepted;
    }

    /**
     * Admits one version-bound explicit recovery attempt without replaying any previous Start.
     */
    public synchronized RebalanceExecutionIntent recover(ControlPrincipal principal, UUID id,
                                                          RebalanceAttempt.Mode mode, long expectedRevision,
                                                          String key) {
        if (mode == RebalanceAttempt.Mode.EXECUTE) {
            throw new IllegalArgumentException("EXECUTE is not a recovery action");
        }
        var current = get(principal, id);
        var plan = store.plan(current.planId());
        Permission permission = recoveryPermission(mode);
        authorize(principal, permission, plan.scope());
        String hash = keyHash(key);
        var retained = new java.util.ArrayList<>(current.previousAttempts());
        retained.add(current.attempt());
        for (var attempt : retained) {
            if (attempt.principalId().equals(principal.principalId()) && attempt.keyHash().equals(hash)) {
                if (attempt.mode() != mode || attempt.expectedRevision() != expectedRevision) {
                    throw new RebalancePlanFailure(RebalancePlanFailure.Reason.KEY_CONFLICT);
                }
                return current;
            }
        }
        if (current.revision() != expectedRevision) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REVISION_CONFLICT, current.revision());
        }
        if (current.released()) {
            return current;
        }
        if (work.active(id) || !current.attempt().finished()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.GROUP_BUSY);
        }
        if (mode == RebalanceAttempt.Mode.RESUME && !current.stage().safeToClose()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        work.checkAdmission();
        long now = System.currentTimeMillis();
        var previous = RebalanceAttemptHistory.next(current, mode, now);
        var attempt = new RebalanceAttempt(UUID.randomUUID(), Math.incrementExact(current.attempt().number()),
                mode, hash, principal.principalId(), expectedRevision, now,
                Math.addExact(now, mode == RebalanceAttempt.Mode.RESUME ? plan.executionBudget().totalMillis() : 30_000),
                0, false);
        var accepted = store.update(id, expectedRevision, before -> before.toBuilder()
                .attempt(attempt).previousAttempts(previous).status(RebalanceExecutionIntent.Status.RUNNING)
                .reason("RECOVERY_" + mode.name()).updatedAt(now).build());
        try {
            audit(principal, accepted, permission);
            work.submit(accepted, plan.executionBudget(), task -> run(task, principal));
        } catch (RuntimeException rejected) {
            finishFailure(id, attempt.attemptId(), "RECOVERY_SCHEDULING_FAILED", 0, false, null);
            throw rejected;
        }
        return accepted;
    }

    private void run(RebalanceTask task, ControlPrincipal principal) {
        try {
            var mode = store.operation(task.operationId()).attempt().mode();
            java.util.function.Consumer<RebalanceExecutionIntent> executePermission = operation ->
                    authorize(principal, Permission.REBALANCE_EXECUTE, store.plan(operation.planId()).scope());
            if (mode == RebalanceAttempt.Mode.EXECUTE) {
                execution.run(task, principal, executePermission);
            } else {
                recovery.run(task, principal, operation -> {
                    var scope = store.plan(operation.planId()).scope();
                    authorize(principal, Permission.OPERATION_READ, scope);
                    authorize(principal, recoveryPermission(mode), scope);
                }, executePermission);
            }
        } catch (RuntimeException failure) {
            String reason = failure instanceof RebalancePlanFailure typed ? typed.reason().name()
                    : failure instanceof GovernedRpcFailure remote ? remote.getMessage()
                    : failure instanceof io.hyperraft.control.security.AuthorizationFailure ? "FORBIDDEN" : "INTERNAL_ERROR";
            boolean replan = failure instanceof RebalancePlanFailure typed
                    && typed.reason() == RebalancePlanFailure.Reason.REPLAN_REQUIRED;
            var conflict = failure instanceof RebalancePlanFailure typed ? typed.conflict() : null;
            finishFailure(task.operationId(), task.attemptId(), reason, task.budget().elapsedMillis(), replan, conflict);
        } finally {
            try {
                var operation = store.operation(task.operationId());
                audit(principal, operation, operation.attempt().mode() == RebalanceAttempt.Mode.EXECUTE
                        ? Permission.REBALANCE_EXECUTE : recoveryPermission(operation.attempt().mode()));
            } catch (RuntimeException unavailable) {
                LOG.log(System.Logger.Level.ERROR, "Rebalance outcome audit unavailable: operation={0}, type={1}",
                        task.operationId(), unavailable.getClass().getSimpleName());
            }
        }
    }

    private void finishFailure(UUID id, UUID attempt, String reason, long elapsed, boolean replan, RebalanceConflict conflict) {
        var current = store.operation(id);
        if (!current.attempt().attemptId().equals(attempt) || current.attempt().finished()) {
            return;
        }
        boolean safe = current.stage().safeToClose();
        var diagnostic = conflict == null ? current.conflict()
                : conflict.forScope(store.plan(current.planId()).scope());
        store.update(id, current.revision(), before -> before.toBuilder().reason(reason).conflict(diagnostic)
                .status(replan && safe ? RebalanceExecutionIntent.Status.REPLAN_REQUIRED
                        : safe ? RebalanceExecutionIntent.Status.PAUSED : RebalanceExecutionIntent.Status.INDETERMINATE)
                .guardedGroup(replan && safe ? null : before.guardedGroup())
                .attempt(before.attempt().finish(elapsed)).updatedAt(System.currentTimeMillis()).build());
    }

    private void authorize(ControlPrincipal principal, Permission permission, List<String> groups) {
        for (String group : groups) {
            authorization.require(principal, permission, new ControlResource.Group(cluster, new GroupId(group)));
        }
    }

    private void audit(ControlPrincipal principal, RebalanceExecutionIntent operation, Permission permission) {
        audit.record(new ControlAuditEvent(Instant.now(), principal.principalId(), permission,
                new ControlResource.Group(cluster, new GroupId(store.plan(operation.planId()).groupOrder().getFirst())),
                new OperationId(operation.operationId()), switch (operation.status()) {
                    case RUNNING -> OperationStatus.RUNNING;
                    case COMPLETED -> OperationStatus.SUCCEEDED;
                    case CLOSED -> OperationStatus.CANCELLED;
                    case INDETERMINATE -> OperationStatus.INDETERMINATE;
                    case PAUSED, REPLAN_REQUIRED -> OperationStatus.FAILED;
                }));
    }

    private static String keyHash(String key) {
        if (key == null || key.isBlank() || key.length() > 128 || key.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 128 visible characters");
        }
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-key-v1", key);
    }

    private static Permission recoveryPermission(RebalanceAttempt.Mode mode) {
        return switch (mode) {
            case CHECK -> Permission.OPERATION_READ;
            case RETIRE, CLOSE -> Permission.OPERATION_CANCEL;
            case RESUME -> Permission.REBALANCE_EXECUTE;
            case EXECUTE -> throw new IllegalArgumentException("not a recovery action");
        };
    }

    @Override
    public synchronized void close() {
        work.close();
    }
}
