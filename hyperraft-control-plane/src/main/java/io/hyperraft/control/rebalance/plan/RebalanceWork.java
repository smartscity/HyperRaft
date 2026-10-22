package io.hyperraft.control.rebalance.plan;

import io.hyperraft.control.operation.OperationCoordinator;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Owns bounded S2 worker lifetimes on the existing Control execution lane.
 *
 * <p>At most four attempts hold worker slots; unresolved durable operations
 * consume no waiting thread. Close joins entered writers, including inline S1
 * children, before the composition root may close either journal or directory lock.
 */
final class RebalanceWork implements AutoCloseable {
    private final OperationCoordinator workers;
    private final Map<UUID, RebalanceTask> active = new HashMap<>();
    private boolean closed;
    private int running;

    RebalanceWork(OperationCoordinator workers) {
        this.workers = Objects.requireNonNull(workers);
    }

    synchronized boolean active(UUID id) {
        return active.containsKey(id);
    }

    synchronized <T> T cancel(UUID id, java.util.function.Supplier<T> publication) {
        var task = active.get(id);
        return task == null ? publication.get() : task.cancel(publication);
    }

    synchronized void checkOpen() {
        if (closed) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.CONTROL_STOPPED);
        }
    }

    synchronized void checkAdmission() {
        checkOpen();
        if (active.size() >= 4) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.GROUP_BUSY);
        }
    }

    synchronized void submit(RebalanceExecutionIntent operation, RebalancePlanBudget policy,
                             Consumer<RebalanceTask> action) {
        checkAdmission();
        if (active.containsKey(operation.operationId()) || operation.attempt().finished()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REVISION_CONFLICT);
        }
        long remaining = operation.attempt().stopsAt() - System.currentTimeMillis();
        boolean recovery = operation.attempt().mode() != RebalanceAttempt.Mode.EXECUTE
                && operation.attempt().mode() != RebalanceAttempt.Mode.RESUME;
        long total = Math.max(1, Math.min(remaining, recovery ? 30_000 : policy.totalMillis()));
        var budget = new RebalanceReadBudget(Duration.ofMillis(total),
                Duration.ofMillis(Math.min(total, recovery ? 30_000 : policy.stallMillis())),
                recovery ? 20 : policy.observationsPerStage());
        var task = new RebalanceTask(operation.operationId(), operation.attempt().attemptId(), budget);
        active.put(operation.operationId(), task);
        try {
            workers.executeGoverned(() -> {
                synchronized (RebalanceWork.this) {
                    if (closed) {
                        active.remove(operation.operationId(), task);
                        task.stop();
                        return;
                    }
                    running++;
                }
                try {
                    action.accept(task);
                } finally {
                    task.stop();
                    synchronized (RebalanceWork.this) {
                        active.remove(operation.operationId(), task);
                        running--;
                        RebalanceWork.this.notifyAll();
                    }
                }
            });
        } catch (RuntimeException rejected) {
            active.remove(operation.operationId(), task);
            task.stop();
            throw rejected;
        }
    }

    @Override
    public void close() {
        java.util.List<RebalanceTask> pending;
        synchronized (this) {
            closed = true;
            pending = java.util.List.copyOf(active.values());
        }
        pending.forEach(RebalanceTask::stop);
        boolean interrupted = false;
        synchronized (this) {
            while (running != 0) {
                try {
                    wait(1000);
                } catch (InterruptedException stopRequested) {
                    interrupted = true;
                }
            }
            active.clear();
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
