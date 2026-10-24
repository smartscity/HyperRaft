package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.rebalance.RebalanceAction;
import io.hyperraft.transport.rpc.AdminGovernanceCommand;
import io.hyperraft.transport.rpc.AdminGovernancePayload;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Owns one prepare/persist/single-Start sequence and bounded read-only completion observation.
 *
 * <p>Every network mutation follows durable authorization. The caller owns the
 * attempt lifetime, authorization callback and terminal error disposition.
 */
final class RebalanceStepExecution {
    private final RebalancePlanStore store;
    private final GovernedAdministration administration;
    private final RebalancePreconditions preconditions;
    private final RebalanceStepObserver observer;

    RebalanceStepExecution(RebalancePlanStore store, GovernedAdministration administration,
                           RebalancePreconditions preconditions, RebalanceStepObserver observer) {
        this.store = Objects.requireNonNull(store);
        this.administration = Objects.requireNonNull(administration);
        this.preconditions = Objects.requireNonNull(preconditions);
        this.observer = Objects.requireNonNull(observer);
    }

    void execute(RebalanceTask task, RebalanceSnapshot snapshot, RebalanceAction.Mutation action,
                 Consumer<RebalanceExecutionIntent> authorize) {
        var operation = current(task);
        var plan = store.plan(operation.planId());
        var intent = RebalanceStepFactory.create(store.authorityId(), operation.operationId(), snapshot, action);
        update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(new RebalanceStep.Preparing(intent)))
                .reason("PREPARING_STEP").build());
        var prepared = task.send(() -> {
            authorize.accept(current(task));
            var timeout = task.budget().rpcTimeout();
            return administration.request(intent.issuerNodeId(), intent.groupId(),
                    new AdminGovernanceCommand.Prepare(intent, Math.min(task.budget().remaining(),
                            java.time.Duration.ofSeconds(30).toNanos())), timeout);
        });
        if (!(prepared instanceof AdminGovernancePayload.Prepared receipt) || !receipt.ticket().matches(intent)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        var step = new RebalanceStep.Prepared(intent, receipt.ticket());
        update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(step)).reason("STEP_PREPARED").build());
        var fresh = preconditions.check(plan, current(task).progress(), task.budget(), step.ticket()).get(intent.groupId());
        RebalanceStepFactory.verifyDispatch(intent, fresh);
        try {
            task.send(() -> {
                authorize.accept(current(task));
                update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(step.consume()))
                        .reason("STEP_SENT_OR_UNKNOWN").build());
                var timeout = task.budget().rpcTimeout();
                return administration.request(intent.issuerNodeId(), intent.groupId(),
                        new AdminGovernanceCommand.Start(step.ticket(), Math.min(task.budget().remaining(),
                                java.time.Duration.ofSeconds(30).toNanos())), timeout);
            });
        } catch (GovernedRpcFailure | RebalancePlanFailure unknown) {
            // SEND_INTENT remains authoritative even for a lost or rejected reply.
            if (!(current(task).stage() instanceof RebalanceStage.Admin sent)
                    || !sent.step().mayHaveBeenSent()) {
                throw unknown;
            }
        }
        for (;;) {
            task.check();
            try {
                var sample = observer.inspect(step.ticket(), task.budget());
                if (sample.evidence().safeToClose()) {
                    var settled = new RebalanceStep.Settled(intent, step.ticket(), true, sample.evidence());
                    update(task, before -> before.toBuilder().stage(new RebalanceStage.Admin(settled))
                            .reason("STEP_SETTLED").build());
                    // Unknown history may release later through CLOSE, but can
                    // never be silently counted as this plan's completed effect.
                    var progress = current(task).progress().advance(plan, settled, sample.snapshot());
                    update(task, before -> before.toBuilder().progress(progress)
                            .stage(new RebalanceStage.Ready()).reason("STEP_VERIFIED").build());
                    task.budget().nextStage();
                    return;
                }
            } catch (GovernedRpcFailure unavailable) {
                // Read-only observation is bounded by the original stage budget.
            } catch (RebalancePlanFailure failure) {
                if (failure.reason() != RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE) {
                    throw failure;
                }
            }
            task.budget().pause();
        }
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
        return store.update(before.operationId(), before.revision(), change);
    }
}
