package io.hyperraft.control.rebalance;

import io.hyperraft.control.placement.GroupPlacementTarget;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;

/**
 * Reconciles immutable Group targets through bounded, shared workers.
 *
 * <p>One worker handles one admitted Group at a time; worker count, active
 * Groups, and per-Node pressure are bounded. There is no per-Group pool,
 * unbounded request queue, automatic placement scheduler, or persisted step
 * counter. Every action completion, timeout, or retry is followed by a fresh
 * observation. Closing stops admission and reports SERVER_STOPPED for accepted
 * operations; it does not roll back an actual Raft change.
 */
public final class RebalanceExecutor implements AutoCloseable {
    private final RebalanceAdministration administration;
    private final RebalancePlanner planner;
    private final RebalanceExecutionPolicy policy;
    private final ActiveRebalances operations;
    private final ManagedExecutor workers;
    private volatile boolean closed;

    /**
     * Creates a shared bounded execution lane owned by this Executor.
     */
    public RebalanceExecutor(RebalanceAdministration administration,
                             RebalanceExecutionPolicy policy) {
        this.administration = Objects.requireNonNull(administration, "administration");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.planner = new RebalancePlanner();
        this.operations = new ActiveRebalances(policy.maxConcurrentGroups(),
                policy.maxConcurrentGroupsPerNode());
        this.workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-rebalance", policy.maxConcurrentGroups(),
                policy.maxConcurrentGroups(), ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
    }

    /**
     * Starts or attaches to one Group's active target operation.
     *
     * <p>A different target for that Group and a full global or per-Node
     * admission budget fail immediately. An ambiguous completion may be
     * resubmitted after the former operation terminates; actual state is read
     * again rather than resuming an old action sequence.
     */
    public CompletableFuture<RebalanceObservation> submit(GroupPlacementTarget target) {
        Objects.requireNonNull(target, "target");
        ActiveRebalances.Admission admission;
        try {
            admission = operations.admit(target);
        } catch (RebalanceFailure failure) {
            return CompletableFuture.failedFuture(failure);
        }
        GroupRebalanceOperation operation = admission.operation();
        if (admission.created()) {
            try {
                workers.executor().execute(() -> reconcile(operation));
            } catch (RejectedExecutionException failure) {
                operation.fail(new RebalanceFailure(RebalanceFailure.Reason.BACKPRESSURE));
                operations.release(operation);
            }
        }
        return operation.result();
    }

    /**
     * Returns bounded active and recent terminal diagnostic snapshots.
     */
    public Map<GroupId, RebalanceStatus> statuses() {
        return operations.statuses();
    }

    private void reconcile(GroupRebalanceOperation operation) {
        RebalanceStallGuard stall = new RebalanceStallGuard();
        try {
            while (!closed && !Thread.currentThread().isInterrupted()
                    && !operation.result().isDone()) {
                try {
                    if (!reconcileOnce(operation, stall)) {
                        return;
                    }
                } catch (RebalanceFailure failure) {
                    if (!handleFailure(operation, failure)) {
                        return;
                    }
                    pause();
                }
            }
            if (!operation.result().isDone()) {
                operation.fail(new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            operation.fail(new RebalanceFailure(RebalanceFailure.Reason.SERVER_STOPPED));
        } catch (RuntimeException failure) {
            operation.failUnexpected(failure);
        } finally {
            operations.release(operation);
        }
    }

    private boolean reconcileOnce(GroupRebalanceOperation operation,
                                  RebalanceStallGuard stall) throws InterruptedException {
        RebalanceObservation actual;
        try {
            actual = administration.observe(operation.target().groupId());
            stall.observed();
        } catch (RebalanceFailure failure) {
            if ((failure.reason() == RebalanceFailure.Reason.TIMEOUT
                    || failure.reason() == RebalanceFailure.Reason.NOT_LEADER
                    || failure.reason() == RebalanceFailure.Reason.LEADERSHIP_CHANGED)
                    && stall.observationFailureExpired(policy.leadershipTimeout())) {
                operation.fail(new RebalanceFailure(RebalanceFailure.Reason.TIMEOUT));
                return false;
            }
            throw failure;
        }
        RebalanceAction action = planner.next(actual, operation.target());
        operation.observed(actual, action);
        if (action instanceof RebalanceAction.Complete) {
            operation.complete(actual);
            return false;
        }
        Duration limit = action instanceof RebalanceAction.Wait wait
                ? waitLimit(wait)
                : ((RebalanceAction.Mutation) action).timeout(policy);
        if (stall.expired(action, limit)) {
            operation.fail(new RebalanceFailure(RebalanceFailure.Reason.TIMEOUT));
            return false;
        }
        if (action instanceof RebalanceAction.Mutation mutation
                && !closed && !operation.result().isDone()) {
            executeMutation(operation, mutation);
        }
        pause();
        return true;
    }

    private void executeMutation(GroupRebalanceOperation operation,
                                 RebalanceAction.Mutation mutation)
            throws InterruptedException {
        try {
            mutation.perform(operation.target().groupId(), administration)
                    .toCompletableFuture()
                    .get(mutation.timeout(policy).toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            operation.retry(RebalanceFailure.Reason.TIMEOUT);
        } catch (ExecutionException failure) {
            handleFailure(operation, failure.getCause());
        }
    }

    private static boolean handleFailure(GroupRebalanceOperation operation, Throwable failure) {
        if (failure instanceof RebalanceFailure typed) {
            if (typed.reason() == RebalanceFailure.Reason.NOT_LEADER
                    || typed.reason() == RebalanceFailure.Reason.LEADERSHIP_CHANGED
                    || typed.reason() == RebalanceFailure.Reason.MEMBERSHIP_CHANGE_IN_PROGRESS
                    || typed.reason() == RebalanceFailure.Reason.REPLICA_BUSY
                    || typed.reason() == RebalanceFailure.Reason.TIMEOUT) {
                operation.retry(typed.reason());
                return true;
            }
            operation.fail(typed);
            return false;
        }
        operation.failUnexpected(failure);
        return false;
    }

    private Duration waitLimit(RebalanceAction.Wait wait) {
        return switch (wait.reason()) {
            case CATCH_UP -> policy.catchUpTimeout();
            case LEADER_UNAVAILABLE, TRANSFER_TARGET_UNAVAILABLE -> policy.leadershipTimeout();
            case CLEANUP_BUSY -> policy.replicaTimeout();
            case MEMBERSHIP_CHANGE -> policy.membershipTimeout();
        };
    }

    private void pause() {
        LockSupport.parkNanos(policy.pollInterval().toNanos());
    }

    @Override
    public void close() {
        closed = true;
        operations.close();
        workers.close();
    }
}
