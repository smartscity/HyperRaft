package io.hyperraft.control.leadership;

import io.hyperraft.control.operation.ControlAuditEvent;
import io.hyperraft.control.operation.ControlAuditSink;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Authorizes preparation, single execution and explicit recovery of leadership transfers.
 *
 * <p>This facade serializes HTTP admission. Dedicated stage owners perform work
 * on the existing bounded Control lane. The journal owns durable intent, the
 * work registry owns send lifetimes, and Raft alone owns leadership.
 */
public final class LeadershipControl implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(LeadershipControl.class.getName());
    private final ClusterId cluster;
    private final AuthorizationPolicy authorization;
    private final ControlAuditSink audit;
    private final LeadershipTransferLedger ledger;
    private final LeadershipWork work;
    private final LeadershipPreparation preparation;
    private final LeadershipExecution execution;
    private final LeadershipRecovery recovery;
    private final Set<NodeId> endpoints;

    public LeadershipControl(ClusterId cluster, LeadershipTransferJournal journal,
                             GovernanceReservations reservations, OperationCoordinator workers,
                             LeadershipAdministration administration, AuthorizationPolicy authorization,
                             ControlAuditSink audit, int maintainedAdminVersionFloor) {
        this.cluster = java.util.Objects.requireNonNull(cluster);
        this.authorization = java.util.Objects.requireNonNull(authorization);
        this.audit = java.util.Objects.requireNonNull(audit);
        endpoints = Set.copyOf(administration.nodes());
        ledger = new LeadershipTransferLedger(journal, reservations);
        work = new LeadershipWork(workers);
        var observer = new LeadershipObserver(administration, ledger);
        var activation = new LeadershipActivation(ledger, observer, maintainedAdminVersionFloor);
        var evidence = new LeadershipEvidence(administration, ledger);
        preparation = new LeadershipPreparation(administration, ledger, observer, activation, work);
        var observation = new LeadershipObservation(ledger, observer, evidence);
        execution = new LeadershipExecution(administration, ledger, observer, evidence, work, observation);
        recovery = new LeadershipRecovery(administration, ledger, observer, activation, evidence, observation, work);
    }

    /**
     * Validates unresolved child bindings before the composition root opens admission.
     *
     * <p>A retained child cannot be recovered through an empty or unrelated S2
     * journal. Completed, released history may outlive the parent's retention.
     */
    public synchronized void validateRebalanceParents(java.util.function.BiPredicate<UUID, UUID> retainsChild) {
        for (var record : ledger.records()) {
            var parent = record.identity().parentOperationId();
            if (parent != null && !record.released()
                    && !retainsChild.test(parent, record.identity().operationId())) {
                throw new io.hyperraft.control.node.ControlMetadataFailure("Unresolved S1 child has no matching S2 parent");
            }
        }
    }

    public synchronized LeadershipTransferView prepare(ControlPrincipal principal, GroupId group,
                                                        NodeId target, String key) {
        return prepare(principal, group, target, key, null, null);
    }

    /**
     * Admits a child only after its Rebalance owner has durably reserved the Group.
     */
    public synchronized LeadershipTransferView prepareChild(ControlPrincipal principal, GroupId group,
                                                             NodeId target, String key, UUID parent, UUID child) {
        return prepare(principal, group, target, key,
                java.util.Objects.requireNonNull(parent), java.util.Objects.requireNonNull(child));
    }

    private LeadershipTransferView prepare(ControlPrincipal principal, GroupId group,
                                            NodeId target, String key, UUID parent, UUID child) {
        work.checkOpen();
        Permission permission = parent == null ? Permission.LEADERSHIP_TRANSFER : Permission.REBALANCE_EXECUTE;
        authorization.require(principal, permission, resource(group));
        if (!endpoints.contains(target)) {
            throw new IllegalArgumentException("unknown transfer target");
        }
        ledger.records().stream().filter(record -> record.identity().groupId().equals(group))
                .forEach(this::expirePrepared);
        var record = ledger.admit(cluster, group, target, principal.principalId(), key, parent, child);
        UUID id = record.identity().operationId();
        work.retain(ledger.records().stream().map(value -> value.identity().operationId())
                .collect(java.util.stream.Collectors.toSet()));
        if (record.stage() instanceof TransferStage.Preparing && ledger.currentProcess(record)
                && work.register(id)) {
            try {
                audit(principal, permission, record);
                schedule(principal, permission, id, work.original(id), preparation::run);
            } catch (RuntimeException rejected) {
                rejectUnscheduled(id, TransferReason.BACKPRESSURE);
                throw rejected;
            }
        }
        return view(principal, id);
    }

    public synchronized LeadershipTransferView execute(ControlPrincipal principal, UUID id, String key) {
        var record = authorized(principal, id, Permission.LEADERSHIP_TRANSFER);
        if (record.identity().parentOperationId() != null) {
            throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
        }
        return execute(principal, record, key, Permission.LEADERSHIP_TRANSFER);
    }

    /**
     * Consumes a predetermined child only while its Rebalance parent still owns the Group.
     */
    public synchronized LeadershipTransferView executeChild(
            ControlPrincipal principal, UUID id, UUID parent, String key) {
        var record = authorized(principal, id, Permission.REBALANCE_EXECUTE);
        ledger.requireParent(record, parent);
        return execute(principal, record, key, Permission.REBALANCE_EXECUTE);
    }

    /**
     * Executes a newly registered parent-authorized child on the existing caller worker.
     *
     * <p>The parent must persist this exact child ID and consume its transfer
     * allowance first. An existing child is returned for reconciliation, never
     * replayed. No network wait occurs while holding this facade's monitor.
     */
    public LeadershipTransferIntent runChild(ControlPrincipal principal, GroupId group,
                                              NodeId target, UUID parent, UUID child) {
        return runChild(principal, group, target, parent, child, java.time.Duration.ofSeconds(30));
    }

    /**
     * Shares the remaining parent deadline instead of allocating another full transfer budget.
     */
    public LeadershipTransferIntent runChild(ControlPrincipal principal, GroupId group,
                                              NodeId target, UUID parent, UUID child, java.time.Duration remaining) {
        return work.withinCaller(() -> runChildAttempt(principal, group, target, parent, child, remaining));
    }

    private LeadershipTransferIntent runChildAttempt(ControlPrincipal principal, GroupId group,
                                                       NodeId target, UUID parent, UUID child,
                                                       java.time.Duration remaining) {
        TransferBudget budget;
        synchronized (this) {
            work.checkOpen();
            authorization.require(principal, Permission.REBALANCE_EXECUTE, resource(group));
            if (!endpoints.contains(target)) {
                throw new IllegalArgumentException("unknown transfer target");
            }
            if (contains(child)) {
                return childEvidence(principal, child, parent);
            }
            var record = ledger.admit(cluster, group, target, principal.principalId(),
                    "rebalance-child-" + child, parent, child);
            work.retain(ledger.records().stream().map(value -> value.identity().operationId())
                    .collect(java.util.stream.Collectors.toSet()));
            var total = remaining.compareTo(java.time.Duration.ofSeconds(30)) > 0
                    ? java.time.Duration.ofSeconds(30) : remaining;
            var advance = total.compareTo(java.time.Duration.ofSeconds(20)) > 0
                    ? java.time.Duration.ofSeconds(20) : total;
            work.register(child, new TransferBudget(advance, total));
            budget = work.original(child);
            audit(principal, Permission.REBALANCE_EXECUTE, record);
        }
        try {
            work.runInline(child, budget, preparation::run);
            synchronized (this) {
                var prepared = childEvidence(principal, child, parent);
                if (!(prepared.stage() instanceof TransferStage.Prepared)) {
                    return prepared;
                }
                authorization.require(principal, Permission.REBALANCE_EXECUTE, resource(group));
                work.original(child);
                budget.remaining(false);
                ledger.update(child, before -> before.execute(
                        LeadershipTransferLedger.keyHash("rebalance-execute-" + child)));
            }
            work.runInline(child, budget, execution::run);
        } catch (RuntimeException failure) {
            rejectUnscheduled(child, TransferReason.INTERNAL_ERROR);
            throw failure;
        } finally {
            audit(principal, Permission.REBALANCE_EXECUTE, ledger.get(child));
        }
        return childEvidence(principal, child, parent);
    }

    /**
     * Supplies exact retained child evidence to its authorized parent, never to a public DTO.
     */
    public synchronized LeadershipTransferIntent childEvidence(ControlPrincipal principal, UUID child, UUID parent) {
        var record = authorized(principal, child, Permission.OPERATION_READ);
        ledger.requireParent(record, parent);
        return record;
    }

    /**
     * Performs explicit parent CHECK or RETIRE on the caller's existing worker.
     *
     * <p>This entry never accepts REVALIDATE_TERM and cannot run another ordinary
     * transfer. The parent has already persisted its recovery identity and budget.
     */
    public LeadershipTransferIntent recoverChild(ControlPrincipal principal, UUID child, UUID parent,
                                                  TransferRecovery.Mode mode, String key,
                                                  java.time.Duration remaining) {
        return work.withinCaller(() -> recoverChildAttempt(principal, child, parent, mode, key, remaining));
    }

    private LeadershipTransferIntent recoverChildAttempt(ControlPrincipal principal, UUID child, UUID parent,
                                                          TransferRecovery.Mode mode, String key,
                                                          java.time.Duration remaining) {
        if (mode == TransferRecovery.Mode.REVALIDATE_TERM) {
            throw new IllegalArgumentException("S2 cannot authorize an election recovery");
        }
        Permission permission = mode == TransferRecovery.Mode.CHECK
                ? Permission.OPERATION_READ : Permission.OPERATION_CANCEL;
        synchronized (this) {
            var record = authorized(principal, child, permission);
            ledger.requireParent(record, parent);
            if (record.released()) {
                return record;
            }
            String hash = LeadershipTransferLedger.keyHash(key);
            var latest = record.recovery().latest();
            if (latest != null && latest.keyHash().equals(hash)) {
                if (latest.mode() != mode) {
                    throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
                }
                return record;
            }
            if (!record.stage().status().terminal() || work.active(child) || record.recovery().active()) {
                throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
            }
            ledger.update(child, before -> before.toBuilder().recovery(new TransferRecovery(
                    before.recovery().election(), new TransferRecovery.Attempt(UUID.randomUUID(), hash, mode,
                    TransferRecovery.State.RUNNING, Instant.now().toString(), 0, TransferReason.NEEDS_RECOVERY),
                    Math.incrementExact(before.recovery().attemptCount()))).build());
        }
        var total = remaining.compareTo(java.time.Duration.ofSeconds(30)) > 0
                ? java.time.Duration.ofSeconds(30) : remaining;
        var budget = new TransferBudget(total, total);
        try {
            work.runInline(child, budget, recovery::run);
        } catch (RuntimeException failure) {
            rejectUnscheduled(child, TransferReason.INTERNAL_ERROR);
            throw failure;
        } finally {
            audit(principal, permission, ledger.get(child));
        }
        return childEvidence(principal, child, parent);
    }

    private LeadershipTransferView execute(ControlPrincipal principal, LeadershipTransferIntent record,
                                            String key, Permission permission) {
        UUID id = record.identity().operationId();
        String hash = LeadershipTransferLedger.keyHash(key);
        expirePrepared(record);
        record = ledger.get(id);
        // An operation's sole execution is consumed independently of the HTTP key.
        if (record.stage().executeKeyHash() != null || record.stage().status().terminal()) {
            return view(principal, id);
        }
        if (!(record.stage() instanceof TransferStage.Prepared) || work.active(id)) {
            throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
        }
        var budget = work.original(id);
        if (!budget.advancing()) {
            throw new TransferControlFailure(TransferReason.TICKET_EXPIRED);
        }
        audit(principal, permission, record);
        ledger.update(id, before -> before.execute(hash));
        try {
            schedule(principal, permission, id, budget, execution::run);
        } catch (RuntimeException rejected) {
            rejectUnscheduled(id, TransferReason.BACKPRESSURE);
            throw rejected;
        }
        return view(principal, id);
    }

    public synchronized LeadershipTransferView recover(ControlPrincipal principal, UUID id,
                                                        TransferRecovery.Mode mode, String key) {
        return recover(principal, id, mode, key, null);
    }

    public synchronized LeadershipTransferView recover(ControlPrincipal principal, UUID id,
                                                        TransferRecovery.Mode mode, String key,
                                                        Long expectedRevision) {
        work.checkOpen();
        java.util.Objects.requireNonNull(mode);
        Permission permission = switch (mode) {
            case CHECK -> Permission.OPERATION_READ;
            case RETIRE -> Permission.LEADERSHIP_TRANSFER;
            case REVALIDATE_TERM -> Permission.LEADERSHIP_RECOVERY;
        };
        var record = authorized(principal, id, permission);
        String hash = LeadershipTransferLedger.keyHash(key);
        expirePrepared(record);
        record = ledger.get(id);
        var latest = record.recovery().latest();
        if (latest != null && latest.keyHash().equals(hash)) {
            if (latest.mode() != mode) {
                throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
            }
            return view(principal, id);
        }
        if (record.released()) {
            return view(principal, id);
        }
        if (mode == TransferRecovery.Mode.REVALIDATE_TERM
                && (expectedRevision == null || expectedRevision != record.revision())) {
            throw new TransferControlFailure(TransferReason.PRECONDITION_CHANGED);
        }
        if (!record.stage().status().terminal() || work.active(id) || record.recovery().active()) {
            throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
        }
        audit(principal, permission, record);
        ledger.update(id, before -> before.toBuilder().recovery(new TransferRecovery(
                before.recovery().election(), new TransferRecovery.Attempt(UUID.randomUUID(), hash, mode,
                TransferRecovery.State.RUNNING, Instant.now().toString(), 0, TransferReason.NEEDS_RECOVERY),
                Math.incrementExact(before.recovery().attemptCount()))).build());
        try {
            schedule(principal, permission, id, new TransferBudget(), recovery::run);
        } catch (RuntimeException rejected) {
            rejectUnscheduled(id, TransferReason.BACKPRESSURE);
            throw rejected;
        }
        return view(principal, id);
    }

    public synchronized LeadershipTransferView get(ControlPrincipal principal, UUID id) {
        expirePrepared(authorized(principal, id, Permission.OPERATION_READ));
        return view(principal, id);
    }

    public synchronized LeadershipTransferView cancel(ControlPrincipal principal, UUID id) {
        work.checkOpen();
        var record = authorized(principal, id, Permission.OPERATION_CANCEL);
        if (!record.stage().status().terminal()) {
            audit(principal, Permission.OPERATION_CANCEL, record);
            if (work.active(id)) {
                work.cancel(id);
            } else {
                ledger.update(id, before -> before.finish(
                        TransferStage.Result.CANCELLED_BEFORE_TRIGGER, TransferReason.CANCELLED));
                try {
                    schedule(principal, Permission.OPERATION_CANCEL, id, work.original(id), execution::closePrepared);
                } catch (RuntimeException unavailable) {
                    rejectUnscheduled(id, TransferReason.BACKPRESSURE);
                    throw unavailable;
                }
            }
        }
        return view(principal, id);
    }

    public synchronized List<LeadershipTransferView> list(ControlPrincipal principal, ControlResource scope) {
        authorization.require(principal, Permission.OPERATION_READ, scope);
        return ledger.records().stream().filter(record -> scope.equals(resource(record.identity().groupId()))
                        || scope instanceof ControlResource.Cluster && scope.clusterId().equals(cluster))
                .map(record -> get(principal, record.identity().operationId())).toList();
    }

    public boolean contains(UUID id) {
        try {
            ledger.get(id);
            return true;
        } catch (LeadershipTransferJournal.JournalLookupFailure missing) {
            if (missing.reason() == LeadershipTransferJournal.JournalLookupFailure.Reason.ARCHIVED) {
                throw missing;
            }
            return false;
        }
    }

    public io.hyperraft.control.operation.OperationHistory history(ControlPrincipal principal, UUID id) {
        authorized(principal, id, Permission.OPERATION_READ);
        return ledger.history(id);
    }

    private LeadershipTransferIntent authorized(ControlPrincipal principal, UUID id, Permission permission) {
        var record = ledger.get(id);
        authorization.require(principal, permission, resource(record.identity().groupId()));
        return record;
    }

    private LeadershipTransferView view(ControlPrincipal principal, UUID id) {
        var snapshot = ledger.snapshot(id);
        var record = snapshot.intent();
        boolean active = work.active(id);
        var modes = new java.util.ArrayList<String>();
        if (!record.released() && record.stage().status().terminal() && !active) {
            addPermitted(modes, "CHECK", principal, Permission.OPERATION_READ, record);
            addPermitted(modes, "RETIRE", principal, Permission.LEADERSHIP_TRANSFER, record);
            if (revalidationHint(record)) {
                addPermitted(modes, "REVALIDATE_TERM", principal, Permission.LEADERSHIP_RECOVERY, record);
            }
        }
        return LeadershipTransferView.from(record, snapshot.blocker()).toBuilder()
                .attemptActive(active).allowedRecoveryModes(List.copyOf(modes)).build();
    }

    private void addPermitted(List<String> modes, String mode, ControlPrincipal principal,
                               Permission permission, LeadershipTransferIntent record) {
        try {
            authorization.require(principal, permission, resource(record.identity().groupId()));
            modes.add(mode);
        } catch (io.hyperraft.control.security.AuthorizationFailure denied) {
            // An absent grant is represented as an unavailable UI action.
        }
    }

    private static boolean revalidationHint(LeadershipTransferIntent record) {
        var ticket = record.stage().ticket();
        var confirmation = record.fence().confirmation();
        var recovery = record.recovery().election();
        return ticket != null && confirmation != null && record.fence().confirmedAt() != null
                && fresh(record.fence().confirmedAt())
                && confirmation.term() == ticket.sourceTerm()
                && confirmation.leaderId().equals(ticket.sourceNodeId())
                && confirmation.incarnation().equals(ticket.sourceIncarnation())
                && (recovery == null || recovery.fence().source() != null
                && recovery.fence().source().kind()
                == io.hyperraft.core.leadership.TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER);
    }

    private static boolean fresh(String observedAt) {
        var elapsed = java.time.Duration.between(Instant.parse(observedAt), Instant.now());
        return !elapsed.isNegative() && elapsed.compareTo(java.time.Duration.ofSeconds(30)) < 0;
    }

    private void expirePrepared(LeadershipTransferIntent record) {
        if (work.closed()) {
            return;
        }
        UUID id = record.identity().operationId();
        if (record.stage() instanceof TransferStage.Prepared && !work.active(id)
                && (!ledger.currentProcess(record) || !work.original(id).advancing())) {
            ledger.update(id, before -> LeadershipCompletion.resolved(before.finish(
                    TransferStage.Result.REJECTED, TransferReason.TICKET_EXPIRED)));
        }
    }

    private void schedule(ControlPrincipal principal, Permission permission, UUID id,
                          TransferBudget budget, Consumer<TransferTask> action) {
        work.submit(id, budget, task -> {
            try {
                action.accept(task);
            } catch (RuntimeException failure) {
                task.stop();
                LOG.log(System.Logger.Level.ERROR, "Leadership worker failed: operation={0}, type={1}",
                        id, failure.getClass().getSimpleName());
                // Publication failure poisons admission; never replace it with a
                // successful in-memory result. Other worker failures still terminate.
                rejectUnscheduled(id, TransferReason.INTERNAL_ERROR);
            } finally {
                try {
                    audit(principal, permission, ledger.get(id));
                } catch (RuntimeException unavailable) {
                    LOG.log(System.Logger.Level.ERROR, "Leadership outcome audit unavailable: operation={0}, type={1}",
                            id, unavailable.getClass().getSimpleName());
                }
            }
        });
    }

    private void rejectUnscheduled(UUID id, TransferReason reason) {
        var record = ledger.get(id);
        if (record.released()) {
            return;
        }
        ledger.update(id, before -> {
            var next = before.finish(before.stage().sendState() == TransferStage.SendState.NOT_SENT
                    ? TransferStage.Result.REJECTED : TransferStage.Result.UNKNOWN_OUTCOME, reason);
            var recovery = next.recovery();
            if (recovery.active()) {
                var attempt = recovery.latest();
                next = next.toBuilder().recovery(new TransferRecovery(recovery.election(),
                        new TransferRecovery.Attempt(attempt.id(), attempt.keyHash(), attempt.mode(),
                                TransferRecovery.State.FINISHED, attempt.startedAt(), attempt.elapsedMillis(), reason),
                        recovery.attemptCount())).build();
            }
            return LeadershipCompletion.resolved(next);
        });
    }

    private void audit(ControlPrincipal principal, Permission permission, LeadershipTransferIntent record) {
        audit.record(new ControlAuditEvent(Instant.now(), principal.principalId(), permission,
                resource(record.identity().groupId()), new OperationId(record.identity().operationId()),
                record.stage().status()));
    }

    private ControlResource.Group resource(GroupId group) {
        return new ControlResource.Group(cluster, group);
    }

    @Override
    public void close() {
        synchronized (this) {
            work.stopAdmission();
        }
        work.close();
    }
}
