package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.TransferStage;
import io.hyperraft.control.rebalance.RebalanceAction;
import io.hyperraft.control.rebalance.RebalancePlanner;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.MembershipDigest;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Orchestrates one sequential attempt using fixed targets and separately owned action lifecycles.
 *
 * <p>No placement recomputation, mutation retry or automatic recovery election
 * occurs here. Only associated persisted step effects advance hard baselines.
 */
final class RebalanceExecution {
    private final RebalancePlanStore store;
    private final RebalancePreconditions preconditions;
    private final RebalancePlanner planner;
    private final RebalanceStepExecution steps;
    private final LeadershipControl leadership;

    RebalanceExecution(RebalancePlanStore store, RebalancePreconditions preconditions,
                       RebalancePlanner planner, RebalanceStepExecution steps, LeadershipControl leadership) {
        this.store = Objects.requireNonNull(store);
        this.preconditions = Objects.requireNonNull(preconditions);
        this.planner = Objects.requireNonNull(planner);
        this.steps = Objects.requireNonNull(steps);
        this.leadership = Objects.requireNonNull(leadership);
    }

    void run(RebalanceTask task, ControlPrincipal principal, Consumer<RebalanceExecutionIntent> authorize) {
        for (;;) {
            task.check();
            var operation = current(task);
            var plan = store.plan(operation.planId());
            authorize.accept(operation);
            if (!(operation.stage() instanceof RebalanceStage.Ready
                    || operation.stage() instanceof RebalanceStage.CatchingUp)) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
            }
            var actual = preconditions.check(plan, operation.progress(), task.budget())
                    .get(new GroupId(operation.guardedGroup()));
            var target = plan.target(operation.guardedGroup());
            RebalanceAction next = operation.stage() instanceof RebalanceStage.CatchingUp catchUp
                    ? caughtUpAction(actual, target, catchUp) : planner.next(actual.actual(), target.placement());
            if (next instanceof RebalanceAction.Complete) {
                if (completeGroup(task, actual)) {
                    return;
                }
                task.budget().nextStage();
            } else if (next instanceof RebalanceAction.Wait wait) {
                if (wait.reason() == RebalanceAction.Wait.Reason.CATCH_UP
                        && !(operation.stage() instanceof RebalanceStage.CatchingUp)) {
                    var receivers = actual.leader().membership().configuration().learners().stream()
                            .filter(node -> actual.nodes().get(node).replicaIncarnation() != null)
                            .sorted(java.util.Comparator.comparing(NodeId::value))
                            .map(node -> new RebalanceStage.Receiver(node.value(),
                                    actual.nodes().get(node).replicaIncarnation().value())).toList();
                    var stage = new RebalanceStage.CatchingUp(actual.progress().commitIndex(), receivers,
                            actual.leader().membership().configurationLogIndex(),
                            MembershipDigest.of(actual.leader().membership()));
                    update(task, before -> before.toBuilder().stage(stage).reason("CATCHING_UP").build());
                    task.budget().nextStage();
                }
                task.budget().pause();
            } else if (next instanceof RebalanceAction.TransferLeadership transfer) {
                transfer(task, principal, transfer, authorize);
                task.budget().nextStage();
            } else {
                steps.execute(task, actual, (RebalanceAction.Mutation) next, authorize);
            }
        }
    }

    private RebalanceAction caughtUpAction(RebalanceSnapshot actual, PreparedRebalancePlan.GroupTarget target,
                                            RebalanceStage.CatchingUp stage) {
        if (actual.leader().membership().configurationLogIndex() != stage.configurationLogIndex()
                || !MembershipDigest.of(actual.leader().membership()).equals(stage.membershipDigest())) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
        }
        for (var receiver : stage.receivers()) {
            var current = actual.nodes().get(new NodeId(receiver.nodeId()));
            if (current == null || current.replicaIncarnation() == null
                    || !current.replicaIncarnation().value().equals(receiver.incarnation())) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.EVIDENCE_UNAVAILABLE);
            }
        }
        return planner.next(actual.actual(), target.placement(), node ->
                stage.receivers().stream().anyMatch(receiver -> receiver.nodeId().equals(node.value()))
                        ? stage.barrier() : actual.progress().commitIndex());
    }

    private void transfer(RebalanceTask task, ControlPrincipal principal, RebalanceAction.TransferLeadership action,
                          Consumer<RebalanceExecutionIntent> authorize) {
        var operation = current(task);
        var plan = store.plan(operation.planId());
        if (!plan.target(operation.guardedGroup()).transferPolicy().candidates().contains(action.target().value())) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
        }
        UUID child = UUID.randomUUID();
        update(task, before -> before.toBuilder()
                .progress(before.progress().consumeTransfer(plan, before.guardedGroup()))
                .stage(new RebalanceStage.Transfer(child, action.target().value(), null, false))
                .reason("S1_CHILD_RESERVED").build());
        var proof = task.send(() -> {
            var before = current(task);
            authorize.accept(before);
            return leadership.runChild(principal, new GroupId(before.guardedGroup()), action.target(),
                    before.operationId(), child, Duration.ofNanos(task.budget().remaining()));
        });
        var stage = new RebalanceStage.Transfer(child, action.target().value(), proof, false);
        update(task, before -> before.toBuilder().stage(stage).reason("S1_CHILD_RESULT").build());
        if (!stage.safeToClose() || !(proof.stage() instanceof TransferStage.Finished finished)
                || finished.result() != TransferStage.Result.TARGET_CONFIRMED
                && finished.result() != TransferStage.Result.ALREADY_LEADER) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        preconditions.check(plan, current(task).progress(), task.budget());
        update(task, before -> before.toBuilder().progress(before.progress().recordTransfer(stage))
                .stage(new RebalanceStage.Ready()).reason("S1_CHILD_VERIFIED").build());
    }

    private boolean completeGroup(RebalanceTask task, RebalanceSnapshot actual) {
        var operation = current(task);
        var plan = store.plan(operation.planId());
        int nextIndex = operation.groupIndex() + 1;
        boolean complete = nextIndex == plan.groupOrder().size();
        try {
            update(task, before -> before.toBuilder().progress(before.progress().complete(before.guardedGroup(), actual))
                    .groupIndex(nextIndex).guardedGroup(complete ? null : plan.groupOrder().get(nextIndex))
                    .stage(new RebalanceStage.Ready()).reason(complete ? "PLAN_COMPLETED" : "GROUP_COMPLETED")
                    .status(complete ? RebalanceExecutionIntent.Status.COMPLETED : RebalanceExecutionIntent.Status.RUNNING)
                    .attempt(complete ? before.attempt().finish(task.budget().elapsedMillis()) : before.attempt())
                    .build());
        } catch (io.hyperraft.control.operation.ControlFailure conflict) {
            if (conflict.code() != io.hyperraft.control.operation.ControlFailure.Code.OPERATION_CONFLICT) {
                throw conflict;
            }
            update(task, before -> before.toBuilder().progress(before.progress().complete(before.guardedGroup(), actual))
                    .groupIndex(nextIndex).guardedGroup(null).stage(new RebalanceStage.Ready())
                    .reason("NEXT_GROUP_BUSY").status(RebalanceExecutionIntent.Status.REPLAN_REQUIRED)
                    .attempt(before.attempt().finish(task.budget().elapsedMillis())).build());
            return true;
        }
        return complete;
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
