package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.TransferRecovery;
import io.hyperraft.control.leadership.TransferStage;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.core.governance.AdminStepObservation;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.transport.rpc.AdminGovernanceCommand;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Owns explicit bounded reconciliation; only RETIRE may close an original remote ticket.
 *
 * <p>CHECK and CLOSE never prepare, start or elect. RESUME enters the normal
 * executor only after settled evidence and hard dependencies permit it. Unknown
 * historical membership or hosting effects require CLOSE and a new preview.
 */
final class RebalanceRecovery {
    private final RebalancePlanStore store;
    private final GovernedAdministration administration;
    private final RebalanceObserver observer;
    private final RebalanceStepObserver stepObserver;
    private final RebalancePreconditions preconditions;
    private final RebalanceExecution execution;
    private final LeadershipControl leadership;

    RebalanceRecovery(RebalancePlanStore store, GovernedAdministration administration,
                      RebalanceObserver observer, RebalanceStepObserver stepObserver,
                      RebalancePreconditions preconditions, RebalanceExecution execution,
                      LeadershipControl leadership) {
        this.store = Objects.requireNonNull(store);
        this.administration = Objects.requireNonNull(administration);
        this.observer = Objects.requireNonNull(observer);
        this.stepObserver = Objects.requireNonNull(stepObserver);
        this.preconditions = Objects.requireNonNull(preconditions);
        this.execution = Objects.requireNonNull(execution);
        this.leadership = Objects.requireNonNull(leadership);
    }

    void run(RebalanceTask task, ControlPrincipal principal, Consumer<RebalanceExecutionIntent> authorizeRecovery,
             Consumer<RebalanceExecutionIntent> authorizeExecution) {
        var mode = current(task).attempt().mode();
        authorizeRecovery.accept(current(task));
        if (current(task).stage() instanceof RebalanceStage.Transfer transfer) {
            reconcileChild(task, principal, transfer, mode);
        } else if (current(task).stage() instanceof RebalanceStage.Admin admin) {
            reconcileAdmin(task, admin.step(), mode, authorizeRecovery);
        }
        if (mode == RebalanceAttempt.Mode.RESUME) {
            prepareResume(task);
            task.budget().nextStage();
            execution.run(task, principal, authorizeExecution);
            return;
        }
        var operation = current(task);
        if (mode == RebalanceAttempt.Mode.CLOSE && !operation.stage().safeToClose()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        boolean unknown = operation.progress().historicalOutcome() == RebalanceProgress.HistoricalOutcome.UNKNOWN
                || unknown(operation.stage());
        update(task, before -> before.toBuilder().reason(mode == RebalanceAttempt.Mode.CLOSE
                        ? unknown ? "CLOSED_WITH_UNKNOWN_HISTORY" : "CLOSED"
                        : before.stage().safeToClose() ? unknown ? "SAFE_TO_CLOSE" : "READY_TO_RESUME" : "NEEDS_RECONCILIATION")
                .status(mode == RebalanceAttempt.Mode.CLOSE ? RebalanceExecutionIntent.Status.CLOSED
                        : unknown ? RebalanceExecutionIntent.Status.INDETERMINATE : RebalanceExecutionIntent.Status.PAUSED)
                .guardedGroup(mode == RebalanceAttempt.Mode.CLOSE ? null : before.guardedGroup())
                .attempt(before.attempt().finish(task.budget().elapsedMillis())).build());
    }

    private void reconcileChild(RebalanceTask task, ControlPrincipal principal, RebalanceStage.Transfer transfer,
                                RebalanceAttempt.Mode mode) {
        if (transfer.safeToClose()) {
            return;
        }
        if (!leadership.contains(transfer.childId())) {
            update(task, before -> before.toBuilder().stage(new RebalanceStage.Transfer(
                    transfer.childId(), transfer.target(), null, true)).reason("S1_CHILD_NEVER_REGISTERED").build());
            return;
        }
        var proof = task.send(() -> leadership.recoverChild(principal, transfer.childId(), task.operationId(),
                mode == RebalanceAttempt.Mode.RETIRE ? TransferRecovery.Mode.RETIRE : TransferRecovery.Mode.CHECK,
                "rebalance-recovery-" + task.attemptId(), Duration.ofNanos(task.budget().remaining())));
        update(task, before -> before.toBuilder().stage(new RebalanceStage.Transfer(
                transfer.childId(), transfer.target(), proof, false)).reason("S1_CHILD_RECONCILED").build());
    }

    private void reconcileAdmin(RebalanceTask task, RebalanceStep step, RebalanceAttempt.Mode mode,
                                Consumer<RebalanceExecutionIntent> authorize) {
        if (step instanceof RebalanceStep.Settled || step.ticket() == null) {
            return;
        }
        if (mode == RebalanceAttempt.Mode.RETIRE) {
            try {
                task.send(() -> {
                    authorize.accept(current(task));
                    var timeout = task.budget().rpcTimeout();
                    return administration.request(step.ticket().issuerNodeId(), step.ticket().groupId(),
                            new AdminGovernanceCommand.Retire(step.ticket(), task.attemptId(), UUID.randomUUID(),
                                    timeout.toNanos()), timeout);
                });
            } catch (GovernedRpcFailure | RebalancePlanFailure unknown) {
                // One Retire attempt only. Its response loss is followed by reads.
                if (!step.mayHaveBeenSent()) {
                    return;
                }
            }
        } else if (!step.mayHaveBeenSent()) {
            // Trusted complete journal establishes that this workflow never sent
            // Start. A passive Prepare cannot cause a business effect on its own.
            return;
        }
        for (;;) {
            task.check();
            try {
                var evidence = stepObserver.reconcile(step.ticket(), task.budget());
                if (evidence.safeToClose()) {
                    update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(new RebalanceStep.Settled(
                            step.intent(), step.ticket(), step.mayHaveBeenSent(), evidence)))
                            .reason("STEP_RECONCILED").build());
                    return;
                }
            } catch (GovernedRpcFailure unavailable) {
                // Failed observations count against the original recovery budget.
            } catch (RebalancePlanFailure failure) {
                if (failure.reason() != RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE) {
                    throw failure;
                }
            }
            task.budget().pause();
        }
    }

    private void prepareResume(RebalanceTask task) {
        var operation = current(task);
        var plan = store.plan(operation.planId());
        if (!operation.stage().safeToClose()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        if (operation.stage() instanceof RebalanceStage.Admin admin) {
            if (admin.step() instanceof RebalanceStep.Settled settled
                    && settled.evidence().owner().effectState() == AdminStepObservation.EffectState.COMPLETED) {
                var actual = observer.group(new GroupId(operation.guardedGroup()), task.budget());
                var actualOwner = actual.nodes().get(settled.intent().issuerNodeId());
                var fresh = new RebalanceStepEvidence(settled.evidence().owner(), actualOwner,
                        actual.leader(), actual.observedAt());
                var refreshed = new RebalanceStep.Settled(settled.intent(), settled.ticket(),
                        settled.mayHaveBeenSent(), fresh);
                var progress = operation.progress().advance(plan, refreshed, actual);
                update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(refreshed)).build());
                update(task, before -> before.toBuilder().progress(progress).stage(new RebalanceStage.Ready()).build());
            } else {
                var progress = operation.progress().recordUnexecuted(admin.step());
                update(task, before -> before.toBuilder().progress(progress).stage(new RebalanceStage.Ready()).build());
            }
        } else if (operation.stage() instanceof RebalanceStage.Transfer transfer) {
            var progress = operation.progress().recordTransfer(transfer);
            update(task, before -> before.toBuilder().progress(progress).stage(new RebalanceStage.Ready()).build());
        } else if (operation.stage() instanceof RebalanceStage.CatchingUp) {
            // A fresh explicit attempt may choose a new read barrier. It does not
            // renew a ticket or preserve match evidence from a previous incarnation.
            update(task, before -> before.toBuilder().stage(new RebalanceStage.Ready()).build());
        }
        preconditions.check(plan, current(task).progress(), task.budget());
    }

    private static boolean unknown(RebalanceStage stage) {
        if (stage instanceof RebalanceStage.Admin admin) {
            return admin.step().mayHaveBeenSent() && (!(admin.step() instanceof RebalanceStep.Settled settled)
                    || settled.evidence().owner().effectState() == AdminStepObservation.EffectState.UNKNOWN);
        }
        if (stage instanceof RebalanceStage.Transfer transfer) {
            return !transfer.childAbsent() && (transfer.proof() == null
                    || transfer.proof().stage() instanceof TransferStage.Finished finished
                    && finished.result() == TransferStage.Result.UNKNOWN_OUTCOME);
        }
        return false;
    }

    private RebalanceExecutionIntent current(RebalanceTask task) {
        var current = store.operation(task.operationId());
        if (!current.attempt().attemptId().equals(task.attemptId()) || current.attempt().finished()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REVISION_CONFLICT);
        }
        return current;
    }

    private RebalanceExecutionIntent update(RebalanceTask task,
                                            java.util.function.UnaryOperator<RebalanceExecutionIntent> change) {
        var before = current(task);
        return store.update(before.operationId(), before.revision(),
                value -> change.apply(value).toBuilder().updatedAt(System.currentTimeMillis()).build());
    }
}
