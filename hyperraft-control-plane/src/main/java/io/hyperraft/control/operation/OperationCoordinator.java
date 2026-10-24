package io.hyperraft.control.operation;

import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;

/**
 * Authorizes and admits bounded long-running Control mutations.
 *
 * <p>HTTP callers receive an OperationId without awaiting Raft work. One
 * shared managed executor owns accepted actions; a full lane rejects before
 * returning an accepted result. Action completion must follow actual-state
 * reconciliation by the capability owner.
 */
public final class OperationCoordinator implements AutoCloseable {
    private final AuthorizationPolicy authorization;
    private final OperationRegistry registry;
    private final ControlAuditSink audit;
    private final ManagedExecutor workers;

    public OperationCoordinator(AuthorizationPolicy authorization,
                                ControlAuditSink audit, int parallelism,
                                int queueCapacity, int historyCapacity) {
        this(authorization, audit, parallelism, queueCapacity, historyCapacity,
                new OperationAdmissionStore() {
                    @Override
                    public List<StoredAdmission> load() {
                        return List.of();
                    }

                    @Override
                    public void save(List<StoredAdmission> admissions) {}
                });
    }

    public OperationCoordinator(AuthorizationPolicy authorization,
                                ControlAuditSink audit, int parallelism,
                                int queueCapacity, int historyCapacity,
                                OperationAdmissionStore store) {
        this(authorization, audit, parallelism, queueCapacity, historyCapacity, store,
                new GovernanceReservations());
    }

    public OperationCoordinator(AuthorizationPolicy authorization,
                                ControlAuditSink audit, int parallelism,
                                int queueCapacity, int historyCapacity,
                                OperationAdmissionStore store, GovernanceReservations reservations) {
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.registry = new OperationRegistry(parallelism + queueCapacity,
                historyCapacity, store, reservations);
        this.workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-control", parallelism, queueCapacity,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    /**
     * Runs a durably admitted capability task on the existing bounded Control lane.
     *
     * <p>The capability owns its state, audit, and proof-based reservation release.
     * This path deliberately has no automatic complete/release finally block.
     */
    public void executeGoverned(Runnable action) {
        Objects.requireNonNull(action);
        try {
            workers.executor().execute(action);
        } catch (RejectedExecutionException full) {
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
    }

    /**
     * Registers an idempotent mutation with per-resource conflict leases.
     *
     * <p>The fingerprint must describe validated semantic input, excluding
     * credentials. A repeated identity and key returns the existing view;
     * changed input fails with OPERATION_CONFLICT.
     */
    public OperationView submit(ControlPrincipal principal, Permission permission,
                                OperationType type, ControlResource resource,
                                Set<ControlResource> conflicts, String idempotencyKey,
                                String fingerprint, OperationAction action) {
        authorization.require(principal, permission, resource);
        Objects.requireNonNull(action, "action");
        OperationRegistry.Admission admission = registry.admit(principal, type,
                resource, conflicts, idempotencyKey, fingerprint);
        ControlOperation operation = admission.operation();
        if (admission.created()) {
            try {
                audit.record(new ControlAuditEvent(Instant.now(),
                        principal.principalId(), permission, resource,
                        operation.view().id(), OperationStatus.PENDING));
            } catch (RuntimeException failure) {
                registry.abort(operation);
                throw new ControlFailure(ControlFailure.Code.INTERNAL_ERROR);
            }
            try {
                workers.executor().execute(() -> execute(operation, permission, action));
            } catch (RejectedExecutionException failure) {
                operation.fail(ControlFailure.Code.BACKPRESSURE);
                try {
                    audit.record(new ControlAuditEvent(Instant.now(),
                            principal.principalId(), permission, resource,
                            operation.view().id(), operation.view().status()));
                } finally {
                    registry.abort(operation);
                }
                throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
            }
        }
        return operation.view();
    }

    public OperationView get(ControlPrincipal principal, OperationId id) {
        OperationView view = registry.get(id);
        authorization.require(principal, Permission.OPERATION_READ, view.resource());
        return view;
    }

    /**
     * Returns bounded diagnostic history after the same scoped read check as detail.
     */
    public OperationHistory history(ControlPrincipal principal, OperationId id) {
        get(principal, id);
        return registry.history(id);
    }

    public List<OperationView> list(ControlPrincipal principal,
                                    ControlResource scope, int offset, int limit) {
        return list(principal, scope, null, null, offset, limit);
    }

    public List<OperationView> list(ControlPrincipal principal,
                                    ControlResource scope, OperationType type,
                                    OperationStatus status, int offset, int limit) {
        authorization.require(principal, Permission.OPERATION_READ, scope);
        return registry.list(scope, type, status, offset, limit);
    }

    /**
     * Returns the filtered history size for server-side operation pagination.
     */
    public long count(ControlPrincipal principal, ControlResource scope,
                      OperationType type, OperationStatus status) {
        authorization.require(principal, Permission.OPERATION_READ, scope);
        return registry.count(scope, type, status);
    }

    public OperationView cancel(ControlPrincipal principal, OperationId id) {
        OperationView view = registry.get(id);
        authorization.require(principal, Permission.OPERATION_CANCEL, view.resource());
        return registry.cancel(id);
    }

    /**
     * Acquires one additional Group lease for a multi-Group operation.
     *
     * <p>The caller releases it after the underlying workflow reaches a safe
     * boundary. This avoids a Cluster-wide lock during Node drain.
     */
    public OperationLease reserve(ControlOperation operation, ControlResource resource) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(resource, "resource");
        registry.reserve(operation, resource);
        return () -> registry.release(operation, resource);
    }

    /**
     * One resource lease released after a safe workflow step.
     */
    @FunctionalInterface
    public interface OperationLease extends AutoCloseable {
        @Override
        void close();
    }

    private void execute(ControlOperation operation, Permission permission,
                         OperationAction action) {
        try {
            if (operation.view().status() == OperationStatus.CANCELLED) {
                return;
            }
            operation.start();
            action.execute(operation);
            operation.cancelledAtSafeBoundary();
            if (operation.view().status() == OperationStatus.RUNNING) {
                operation.complete("Actual state verified");
            }
        } catch (ControlFailure failure) {
            operation.fail(failure.code());
        } catch (RuntimeException failure) {
            operation.fail(ControlFailure.Code.INTERNAL_ERROR);
        } finally {
            registry.release(operation);
            OperationView view = operation.view();
            audit.record(new ControlAuditEvent(Instant.now(), view.principalId(),
                    permission, view.resource(), view.id(), view.status()));
        }
    }

    @Override
    public void close() {
        registry.close();
        workers.close();
    }

    /**
     * Executes one accepted workflow on the shared worker and reconciles
     * actual cluster state before returning.
     */
    @FunctionalInterface
    public interface OperationAction {
        void execute(ControlOperation operation);
    }
}
