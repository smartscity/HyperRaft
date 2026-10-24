package io.hyperraft.control.leadership;

import io.hyperraft.control.operation.OperationCoordinator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Owns per-operation task exclusion and original budgets on the shared Control lane.
 *
 * <p>Prepared operations retain only a budget, never a waiting thread. The
 * registry is bounded by the journal and does not persist authority itself.
 */
final class LeadershipWork implements AutoCloseable {
    private final OperationCoordinator workers;
    private final Map<UUID, TransferBudget> originalBudgets = new HashMap<>();
    private final Map<UUID, TransferTask> active = new HashMap<>();
    private boolean closed;
    private int running;

    LeadershipWork(OperationCoordinator workers) {
        this.workers = Objects.requireNonNull(workers);
    }

    synchronized TransferBudget original(UUID operationId) {
        checkOpen();
        TransferBudget budget = originalBudgets.get(operationId);
        if (budget == null) {
            throw new TransferControlFailure(TransferReason.CONTROL_RESTARTED);
        }
        return budget;
    }

    synchronized boolean register(UUID id) {
        return register(id, new TransferBudget());
    }

    synchronized boolean register(UUID id, TransferBudget budget) {
        checkOpen();
        if (originalBudgets.containsKey(id)) {
            return false;
        }
        if (originalBudgets.size() >= LeadershipTransferJournal.MAX_RECORDS) {
            throw new TransferControlFailure(TransferReason.BACKPRESSURE);
        }
        originalBudgets.put(id, Objects.requireNonNull(budget));
        return true;
    }

    synchronized boolean active(UUID id) {
        return active.containsKey(id);
    }

    synchronized void submit(UUID id, TransferBudget budget, Consumer<TransferTask> action) {
        checkOpen();
        if (active.containsKey(id)) {
            throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
        }
        if (active.size() >= LeadershipTransferJournal.MAX_RECORDS) {
            throw new TransferControlFailure(TransferReason.BACKPRESSURE);
        }
        var task = new TransferTask(id, budget);
        active.put(id, task);
        try {
            workers.executeGoverned(() -> {
                synchronized (LeadershipWork.this) {
                    if (closed) {
                        active.remove(id, task);
                        task.stop();
                        return;
                    }
                    running++;
                }
                try {
                    action.accept(task);
                } finally {
                    task.finish();
                    synchronized (LeadershipWork.this) {
                        active.remove(id, task);
                        running--;
                        LeadershipWork.this.notifyAll();
                    }
                }
            });
        } catch (RuntimeException rejected) {
            active.remove(id, task);
            task.stop();
            throw rejected;
        }
    }

    synchronized void cancel(UUID id) {
        TransferTask task = active.get(id);
        if (task != null) {
            task.cancel();
        }
    }

    /**
     * Runs a delegated child on its parent's existing Control worker.
     *
     * <p>It uses the same exclusion, send lifetime and shutdown join as scheduled
     * work. The parent never occupies a worker while waiting for another worker
     * from the same bounded pool, including when that pool has only one thread.
     */
    void runInline(UUID id, TransferBudget budget, Consumer<TransferTask> action) {
        TransferTask task;
        synchronized (this) {
            checkOpen();
            if (active.containsKey(id) || active.size() >= LeadershipTransferJournal.MAX_RECORDS) {
                throw new TransferControlFailure(TransferReason.OPERATION_CONFLICT);
            }
            task = new TransferTask(id, budget);
            active.put(id, task);
            running++;
        }
        try {
            action.accept(task);
        } finally {
            task.finish();
            synchronized (this) {
                active.remove(id, task);
                running--;
                notifyAll();
            }
        }
    }

    /**
     * Publishes PREPARED or a terminal result only after this task loses send permission.
     *
     * <p>Execute admission uses this same monitor, so it cannot observe PREPARED
     * while a preparation task still owns the operation's active slot.
     */
    synchronized void publishIdle(UUID id, TransferTask task, Runnable publication) {
        if (active.get(id) != task) {
            throw new IllegalStateException("task no longer owns the operation");
        }
        task.finish();
        publication.run();
        active.remove(id, task);
    }

    synchronized void retain(Set<UUID> retainedIds) {
        originalBudgets.keySet().removeIf(id -> !retainedIds.contains(id) && !active.containsKey(id));
    }

    /**
     * Joins an entire delegated call, including the gap between preparation and execution.
     */
    <T> T withinCaller(java.util.function.Supplier<T> action) {
        synchronized (this) {
            checkOpen();
            running++;
        }
        try {
            return action.get();
        } finally {
            synchronized (this) {
                running--;
                notifyAll();
            }
        }
    }

    synchronized void stopAdmission() {
        closed = true;
    }

    synchronized boolean closed() {
        return closed;
    }

    @Override
    public void close() {
        java.util.List<TransferTask> pending;
        synchronized (this) {
            closed = true;
            pending = java.util.List.copyOf(active.values());
        }
        // Do not hold this registry's monitor while joining each task's send
        // section: worker completion takes the registry monitor to leave.
        pending.forEach(TransferTask::stop);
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
            originalBudgets.clear();
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    synchronized void checkOpen() {
        if (closed) {
            throw new TransferControlFailure(TransferReason.CONTROL_STOPPED);
        }
    }
}
